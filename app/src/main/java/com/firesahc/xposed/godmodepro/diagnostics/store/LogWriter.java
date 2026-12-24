package com.firesahc.xposed.godmodepro.diagnostics.store;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Producers share only the admission lock. All segment I/O belongs to the writer. */
public final class LogWriter implements AutoCloseable {
    private static final Pattern SEGMENT = Pattern.compile("segment-([0-9]{1,19})\\.(open|jsonl)");
    private static final String PENDING = ":clearing";
    private final Path root;
    private final LogWriterConfig config;
    private final EnumMap<LogPartition, Partition> partitions = new EnumMap<>(LogPartition.class);
    private final Object monitor = new Object();
    private final Thread worker;
    private volatile long generation, failures, lastSyncMs;
    private volatile IOException terminalFailure;
    private IOException pendingFailure;
    private boolean closed, clearing;
    private Request request;

    public LogWriter(Path root, LogWriterConfig config) throws IOException {
        this(root, config, () -> root.toFile().getUsableSpace());
    }

    private final LongSupplier usableSpace;

    LogWriter(Path root, LogWriterConfig config, LongSupplier usableSpace) throws IOException {
        this.usableSpace = usableSpace;
        this.root = root;
        this.config = config;
        Files.createDirectories(root);
        for (LogPartition role : LogPartition.values()) partitions.put(role, new Partition(role));
        restoreGeneration();
        for (Partition p : partitions.values()) {
            try { p.recover(); }
            catch (IOException | RuntimeException failure) { p.failed(failure); }
        }
        worker = new Thread(this::run, "GodModePro-LogWriter");
        worker.setDaemon(true);
        worker.start();
    }

    public long generation() { return generation; }
    public long failures() { return failures; }
    private volatile boolean lowSpace;
    private long nextSpaceCheck;
    public boolean lowSpace() { return lowSpace; }

    private boolean spaceAvailable() {
        long now = System.nanoTime();
        if (nextSpaceCheck == 0 || now >= nextSpaceCheck) {
            long free = usableSpace.getAsLong();
            lowSpace = free < (lowSpace ? 64L : 32L) * 1024 * 1024;
            nextSpaceCheck = now + TimeUnit.SECONDS.toNanos(lowSpace ? 30 : 5);
        }
        return !lowSpace;
    }
    public long lastSyncMs() { return lastSyncMs; }
    public long appendedCount(LogPartition partition) { return partitions.get(partition).appended; }
    public long syncedCount(LogPartition partition) { return partitions.get(partition).synced; }
    public long droppedCount(LogPartition partition) { return partitions.get(partition).queue.dropped(); }

    public LogAppendResult append(LogPartition partition, DiagnosticEvent event) {
        if (partition == null || event == null) return LogAppendResult.CLOSED;
        if (event.generation() != generation) return LogAppendResult.STALE_GENERATION;
        if (!event.level().isAtLeast(config.minimumLevel())) return LogAppendResult.DROPPED;
        byte[] line = event.toJsonLine().getBytes(StandardCharsets.UTF_8);
        if (line.length >
                Math.min(config.segmentBytes(), config.maxEventBytes())) return LogAppendResult.TOO_LARGE;
        synchronized (monitor) {
            if (event.generation() != generation) return LogAppendResult.STALE_GENERATION;
            if (closed || clearing) return LogAppendResult.CLOSED;
            BoundedPartitionQueue queue = partitions.get(partition).queue;
            if (!queue.offer(event.level(), line, null)) return LogAppendResult.DROPPED;
            if (queue.size() == 1) monitor.notifyAll();
            return LogAppendResult.ACCEPTED;
        }
    }

    public LogAppendResult append(LogPartition partition,
                                  com.firesahc.xposed.godmodepro.diagnostics.api.DiagnosticEvent event) {
        if (event == null) return LogAppendResult.CLOSED;
        return append(partition, DiagnosticEvent.fromApi(event, generation));
    }

    public void flush() throws IOException { submit(false); }
    void discardWaiting() {
        for (Partition p : partitions.values()) p.queue.discardWaiting();
    }
    public long clear() throws IOException { return submit(true); }

    // Freeze the exact prefix here, so subsequent offers cannot evict it or starve flush.
    private synchronized long submit(boolean clear) throws IOException {
        Request next = new Request(clear);
        synchronized (monitor) {
            if (closed || request != null) throw new IOException("Writer unavailable");
            clearing = clear;
            for (Partition p : partitions.values()) p.queue.freeze();
            request = next;
            monitor.notifyAll();
        }
        try { next.done.await(); }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
        }
        if (next.error != null) throw next.error;
        return generation;
    }

    @Override public void close() throws IOException {
        synchronized (monitor) {
            closed = true;
            monitor.notifyAll();
        }
        try { worker.join(10_000); }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
        }
        if (worker.isAlive()) throw new IOException("Writer did not stop");
        if (terminalFailure != null) throw terminalFailure;
    }

    private void run() {
        try {
            long nextSync = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(config.syncIntervalMs);
            long nextSweep = System.nanoTime() + TimeUnit.MINUTES.toNanos(1);
            while (true) {
                Request current;
                boolean closing;
                synchronized (monitor) {
                    current = request;
                    closing = current == null && closed;
                    if (closing) {
                        for (Partition p : partitions.values()) p.queue.freeze();
                        current = new Request(false);
                    }
                    if (current == null) {
                        long now = System.nanoTime();
                        long delay = Math.min(nextSync - now, nextSweep - now);
                        for (Partition p : partitions.values()) {
                            if (p.queue.size() == 0) continue;
                            long retry = p.retryAfter == 0 ? 0 : p.retryAfter - now;
                            if (lowSpace) retry = Math.max(retry, nextSpaceCheck - now);
                            delay = Math.min(delay, retry);
                        }
                        if (delay > 0) {
                            TimeUnit.NANOSECONDS.timedWait(monitor, delay);
                            continue;
                        }
                    }
                }
                if (current != null) {
                    execute(current);
                    if (closing) {
                        terminalFailure = current.error;
                        break;
                    }
                } else for (Partition p : partitions.values()) {
                    synchronized (monitor) {
                        if (request != null || closed) break;
                        if (p.queue.size() == 0 || p.retryAfter != 0 && System.nanoTime() < p.retryAfter) continue;
                    }
                    if (!spaceAvailable()) break;
                    p.writeHead(false);
                }
                long now = System.nanoTime();
                if (now - nextSync >= 0) {
                    syncAll();
                    nextSync = now + TimeUnit.MILLISECONDS.toNanos(config.syncIntervalMs);
                }
                if (now - nextSweep >= 0) {
                    for (Partition p : partitions.values()) {
                        try { p.maintain(); }
                        catch (IOException | RuntimeException failure) { p.failed(failure); }
                    }
                    nextSweep = now + TimeUnit.MINUTES.toNanos(1);
                }
            }
        } catch (InterruptedException | RuntimeException e) {
            terminalFailure = new IOException(e);
            failures++;
        } finally {
            synchronized (monitor) {
                closed = true;
                if (request != null) {
                    request.error = new IOException("Writer stopped", terminalFailure);
                    request.done.countDown();
                }
            }
            syncAll();
            for (Partition p : partitions.values()) p.release();
            if (terminalFailure == null) terminalFailure = pendingFailure;
        }
    }

    private void execute(Request current) {
        if (current.clear) {
            try {
                for (Partition p : partitions.values()) {
                    p.queue.drain();
                    p.retryAfter = 0;
                }
                long next = randomGeneration();
                persist(next, true);
                generation = next;
                for (Partition p : partitions.values()) p.release();
                finishClear();
                lastSyncMs = 0;
                pendingFailure = null;
            } catch (IOException | RuntimeException failure) {
                // A rename may already have committed. Only restart may resume admission.
                failures++;
                current.error = new IOException("Clear incomplete", failure);
                synchronized (monitor) { closed = true; }
            }
        } else {
            // One immediate probe per barrier. A failed head stays charged to the queue.
            nextSpaceCheck = 0;
            for (Partition p : partitions.values()) {
                while (p.queue.hasFrozen()) {
                    if (!spaceAvailable()) {
                        current.error = new IOException("Low disk space");
                        break;
                    }
                    if (!p.writeHead(true)) break;
                }
                p.queue.thaw();
            }
            syncAll();
            if (pendingFailure != null) current.error = pendingFailure;
            pendingFailure = null;
        }
        synchronized (monitor) {
            clearing = false;
            request = null;
            current.done.countDown();
        }
    }

    private void syncAll() {
        for (Partition p : partitions.values()) {
            try { p.sync(); }
            catch (IOException | RuntimeException failure) { p.failed(failure); }
        }
    }

    private static final class Request {
        final boolean clear;
        final CountDownLatch done = new CountDownLatch(1);
        IOException error;
        Request(boolean clear) { this.clear = clear; }
    }

    private final class Partition {
        final LogPartition role;
        final Path directory;
        final BoundedPartitionQueue queue;
        volatile long appended, synced;
        long unforced;
        FileChannel channel;
        Path active;
        long sequence, bytes, started, sealedBytes, retryAfter;
        boolean dirty, ready;

        Partition(LogPartition role) {
            this.role = role;
            queue = new BoundedPartitionQueue(config.queueCapacity(role), config.queueBytes(role));
            directory = root.resolve(role.directory());
        }

        void failed(Exception failure) {
            failed(failure, true);
        }

        void failed(Exception failure, boolean report) {
            retryAfter = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            failures++;
            if (report && pendingFailure == null) pendingFailure = new IOException(role.name(), failure);
            release();
        }

        void release() {
            if (channel != null) {
                try { channel.close(); }
                catch (IOException e) {
                    failures++;
                    if (pendingFailure == null) pendingFailure = e;
                }
            }
            channel = null;
            active = null;
            ready = dirty = false;
            unforced = 0;
        }

        void sync() throws IOException {
            if (!dirty) return;
            channel.force(true);
            synced += unforced;
            unforced = 0;
            lastSyncMs = System.currentTimeMillis();
            dirty = false;
        }

        boolean writeHead(boolean barrier) {
            byte[] line = queue.beginWrite();
            if (line == null) return false;
            boolean success = false;
            try {
                retryAfter = 0;
                if (!ready) recover();
                long now = System.currentTimeMillis();
                if (active != null && (bytes + line.length > config.segmentBytes() || newDay(now))) seal();
                if (active == null) {
                    prune(1, line.length);
                    Path path = directory.resolve(String.format(Locale.ROOT, "segment-%06d.open", ++sequence));
                    channel = FileChannel.open(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
                    active = path;
                    started = now;
                    bytes = 0;
                } else {
                    if (sealedBytes + bytes + line.length > config.quota(role)) prune(0, line.length);
                    if (channel == null) channel = FileChannel.open(active, StandardOpenOption.APPEND);
                }
                writeFully(channel, line);
                bytes += line.length;
                dirty = true;
                appended++;
                unforced++;
                success = true;
                return true;
            } catch (IOException | RuntimeException e) {
                // A retained head can be retried, but releasing a dirty channel loses its force guarantee.
                failed(e, barrier || dirty);
                return false;
            } finally {
                queue.finishWrite(success);
            }
        }

        boolean newDay(long now) {
            return now < started || now / 86_400_000L != started / 86_400_000L;
        }

        void maintain() throws IOException {
            if (!ready) return;
            if (active != null && newDay(System.currentTimeMillis())) seal();
            prune(0, 0);
        }

        void seal() throws IOException {
            sync();
            if (channel != null) channel.close();
            channel = null;
            sealPath(active);
            active = null;
            bytes = 0;
        }

        void sealPath(Path path) throws IOException {
            Path sealed = path.resolveSibling(path.getFileName().toString().replace(".open", ".jsonl"));
            if (Files.exists(sealed)) throw new IOException("Duplicate segment");
            Files.move(path, sealed, StandardCopyOption.ATOMIC_MOVE);
        }

        List<Segment> segments() throws IOException {
            List<Segment> result = new ArrayList<>();
            try (DirectoryStream<Path> files = Files.newDirectoryStream(directory)) {
                for (Path file : files) {
                    Matcher match = SEGMENT.matcher(file.getFileName().toString());
                    if (match.matches()) result.add(new Segment(file, Long.parseLong(match.group(1)),
                            match.group(2).equals("open")));
                }
            }
            result.sort(Comparator.comparingLong(Segment::number));
            return result;
        }

        void recover() throws IOException {
            Files.createDirectories(directory);
            List<Segment> files = segments();
            sequence = files.isEmpty() ? 0 : files.get(files.size() - 1).number;
            bytes = 0;
            for (Segment s : files) {
                if (!s.open) continue;
                long size = recoverTail(s.path);
                long first = startTime(s.path);
                if (s.number == sequence && !expired(first)) {
                    active = s.path;
                    started = first;
                    bytes = size;
                } else sealPath(s.path);
            }
            if (active != null && newDay(System.currentTimeMillis())) seal();
            prune(0, 0);
            ready = true;
        }

        long startTime(Path path) throws IOException {
            var attrs = Files.readAttributes(path, java.nio.file.attribute.BasicFileAttributes.class);
            long created = attrs.creationTime().toMillis();
            long modified = attrs.lastModifiedTime().toMillis();
            return created > 0 ? Math.min(created, modified) : modified;
        }

        boolean expired(long start) {
            long now = System.currentTimeMillis();
            return start > now || start <= now - role.retentionMs;
        }

        void prune(int extraFiles, int extraBytes) throws IOException {
            List<Segment> files = segments();
            long total = 0;
            int count = files.size() + extraFiles;
            for (Segment s : files) total += Files.size(s.path);
            for (Segment s : files) {
                if (s.path.equals(active)) continue;
                if (count <= role.maxSegments && total + extraBytes <= config.quota(role)
                        && !expired(startTime(s.path))) continue;
                total -= Files.size(s.path);
                Files.delete(s.path);
                count--;
            }
            if (total + extraBytes > config.quota(role)) throw new IOException("Partition full");
            sealedBytes = total - bytes;
        }
    }

    private record Segment(Path path, long number, boolean open) {}

    private long recoverTail(Path path) throws IOException {
        try (FileChannel file = FileChannel.open(path, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
            long end = Math.min(file.size(), config.segmentBytes());
            ByteBuffer block = ByteBuffer.allocate(4096);
            outer: while (end > 0) {
                int length = (int) Math.min(block.capacity(), end);
                block.clear().limit(length);
                file.position(end - length);
                while (block.hasRemaining()) if (file.read(block) <= 0) throw new IOException("Short read");
                for (int i = length - 1; i >= 0; i--) {
                    if (block.get(i) == '\n') break outer;
                    end--;
                }
            }
            if (end != file.size()) file.truncate(end);
            file.force(true);
            return end;
        }
    }

    private long randomGeneration() {
        SecureRandom random = new SecureRandom();
        long value;
        do { value = random.nextLong() & Long.MAX_VALUE; } while (value == 0 || value == generation);
        return value;
    }

    private void restoreGeneration() throws IOException {
        Path path = root.resolve("generation");
        if (Files.notExists(path)) {
            for (Partition p : partitions.values()) {
                if (Files.isDirectory(p.directory) && !p.segments().isEmpty())
                    throw new IOException("Missing generation");
            }
            generation = randomGeneration();
            persist(generation, false);
            return;
        }
        if (Files.size(path) > 64) throw new IOException("Invalid generation");
        String state = new String(Files.readAllBytes(path), StandardCharsets.US_ASCII).trim();
        boolean pending = state.endsWith(PENDING);
        if (pending) state = state.substring(0, state.length() - PENDING.length());
        try { generation = Long.parseLong(state); }
        catch (NumberFormatException e) { throw new IOException("Invalid generation", e); }
        if (generation <= 0) throw new IOException("Invalid generation");
        if (pending) finishClear();
    }

    private void finishClear() throws IOException {
        for (Partition p : partitions.values()) {
            Files.createDirectories(p.directory);
            for (Segment s : p.segments()) Files.delete(s.path);
            syncDirectory(p.directory);
        }
        persist(generation, false);
    }

    private void persist(long value, boolean pending) throws IOException {
        Path temp = root.resolve("generation.tmp");
        try (FileChannel file = FileChannel.open(temp, StandardOpenOption.WRITE,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
            writeFully(file, (value + (pending ? PENDING : "")).getBytes(StandardCharsets.US_ASCII));
            file.force(true);
        }
        Files.move(temp, root.resolve("generation"), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING);
        syncDirectory(root);
    }

    static void syncDirectory(Path path) throws IOException {
        // Windows does not support opening directory handles through FileChannel.
        if (java.io.File.separatorChar == '\\') return;
        try (FileChannel directory = FileChannel.open(path, StandardOpenOption.READ)) {
            directory.force(true);
        }
    }

    private static void writeFully(FileChannel file, byte[] bytes) throws IOException {
        ByteBuffer data = ByteBuffer.wrap(bytes);
        while (data.hasRemaining()) if (file.write(data) <= 0) throw new IOException("Short write");
    }
}
