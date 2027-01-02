package com.firesahc.xposed.godmodepro.rule;

import com.firesahc.xposed.godmodepro.rule.Rule.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Schema 8 uses unpadded Base64url. Enum names are wire identifiers, never ordinals. */
public final class RuleCodec {
    public static final int SCHEMA = 8;
    public static final int MAX_LENGTH = 8192;
    public static final int MAX_SNAPSHOT_LENGTH = 64_000;
    private static final int WINDOW_DISMISS = 1;
    private static final int ELEMENT_REMOVE = 2;
    private static final int ELEMENT_MODIFY = 3;

    private RuleCodec() {}

    public enum Reason {
        UNSUPPORTED_VERSION, MALFORMED, READ_FAILED, RULE_TOO_LONG, SNAPSHOT_TOO_LONG,
        WRONG_PACKAGE, DUPLICATE_ID, DUPLICATE_BEHAVIOR
    }

    public static final class Failure extends IllegalArgumentException {
        private final Reason reason;

        private Failure(Reason reason) { this(reason, null); }

        private Failure(Reason reason, Throwable cause) {
            super(reason.name(), cause);
            this.reason = reason;
        }

        public Reason reason() { return reason; }
    }

    @FunctionalInterface
    public interface SnapshotReader {
        List<String> read() throws IOException;
    }

    public static List<Rule> readSnapshot(String packageName, SnapshotReader source) {
        List<String> rows;
        try {
            rows = source.read();
        } catch (IOException | RuntimeException failure) {
            throw new Failure(Reason.READ_FAILED, failure);
        }
        return decodeSnapshot(packageName, rows);
    }

    /** Publish only the complete result. A successful empty read must supply an empty list. */
    public static List<Rule> decodeSnapshot(String packageName, List<String> rows) {
        if (rows == null) throw new Failure(Reason.READ_FAILED);
        if (packageName == null || packageName.trim().isEmpty()) throw new Failure(Reason.WRONG_PACKAGE);
        Set<String> ids = new HashSet<>();
        Set<Behavior> behaviors = new HashSet<>();
        List<Rule> rules = new ArrayList<>();
        int remaining = MAX_SNAPSHOT_LENGTH;
        for (String row : rows) {
            checkLength(row);
            remaining -= row.length();
            if (remaining < 0) throw new Failure(Reason.SNAPSHOT_TOO_LONG);
            Rule rule = decode(row);
            if (!packageName.equals(rule.packageName())) throw new Failure(Reason.WRONG_PACKAGE);
            if (!ids.add(rule.id())) throw new Failure(Reason.DUPLICATE_ID);
            if (!behaviors.add(rule.behaviorKey())) throw new Failure(Reason.DUPLICATE_BEHAVIOR);
            rules.add(rule);
        }
        return Collections.unmodifiableList(rules);
    }

    private static void checkLength(String row) {
        if (row == null) throw new Failure(Reason.MALFORMED);
        if (row.length() > MAX_LENGTH) throw new Failure(Reason.RULE_TOO_LONG);
    }

    public static String encode(Rule rule) {
        if (rule == null) throw new Failure(Reason.MALFORMED);
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeByte(SCHEMA);
            out.writeByte(action(rule));
            out.writeUTF(rule.id());
            out.writeUTF(rule.packageName());
            WindowSelector window = rule.window();
            out.writeUTF(window.kind().name());
            out.writeUTF(window.host());
            writeString(out, window.owner());
            out.writeByte(window.features().size());
            for (ElementConditions feature : window.features()) writeConditions(out, feature);
            if (rule instanceof ElementRule element) {
                ItemScope item = element.item();
                out.writeBoolean(item != null);
                if (item != null) {
                    writeElement(out, item.container());
                    writeString(out, item.rootClass());
                    out.writeBoolean(item.viewType() != null);
                    if (item.viewType() != null) out.writeInt(item.viewType());
                }
                writeConditions(out, element.conditions());
                out.writeUTF(element.target().name());
                writeOperation(out, element.operation());
            }
            String row = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes.toByteArray());
            checkLength(row);
            return row;
        } catch (IOException failure) {
            throw new Failure(Reason.MALFORMED, failure);
        }
    }

    public static Rule decode(String row) {
        checkLength(row);
        try {
            DataInputStream in = new DataInputStream(
                    new ByteArrayInputStream(Base64.getUrlDecoder().decode(row)));
            if (in.readUnsignedByte() != SCHEMA) throw new Failure(Reason.UNSUPPORTED_VERSION);
            int action = in.readUnsignedByte();
            String id = in.readUTF();
            String pkg = in.readUTF();
            WindowSelector window = new WindowSelector(Kind.valueOf(in.readUTF()), in.readUTF(),
                    readString(in), readFeatures(in));
            Rule rule;
            if (action == WINDOW_DISMISS) {
                rule = new WindowRule(id, pkg, window);
            } else if (action == ELEMENT_REMOVE || action == ELEMENT_MODIFY) {
                ItemScope item = in.readBoolean() ? new ItemScope(readElement(in), readString(in),
                        in.readBoolean() ? in.readInt() : null) : null;
                ElementConditions conditions = readConditions(in);
                var selector = new ElementTargetSelector(window, item, conditions, Target.valueOf(in.readUTF()));
                rule = new ElementRule(id, pkg, selector, readOperation(in, action));
            } else {
                throw new Failure(Reason.MALFORMED);
            }
            // Reject padding, alternate boolean values, unnormalized fields and trailing bytes.
            if (in.available() != 0 || !encode(rule).equals(row)) throw new Failure(Reason.MALFORMED);
            return rule;
        } catch (Failure failure) {
            throw failure;
        } catch (IOException | IllegalArgumentException failure) {
            throw new Failure(Reason.MALFORMED, failure);
        }
    }

    private static List<ElementConditions> readFeatures(DataInputStream in) throws IOException {
        int count = in.readUnsignedByte();
        if (count > WindowSelector.MAX_FEATURES) throw new Failure(Reason.MALFORMED);
        var features = new ArrayList<ElementConditions>(count);
        for (int i = 0; i < count; i++) features.add(readConditions(in));
        return features;
    }

    private static void writeConditions(DataOutputStream out, ElementConditions conditions) throws IOException {
        writeElement(out, conditions.self());
        out.writeBoolean(conditions.descendant() != null);
        if (conditions.descendant() != null) writeElement(out, conditions.descendant());
    }

    private static ElementConditions readConditions(DataInputStream in) throws IOException {
        return new ElementConditions(readElement(in), in.readBoolean() ? readElement(in) : null);
    }

    private static int action(Rule rule) {
        if (rule instanceof WindowRule) return WINDOW_DISMISS;
        ElementOperation operation = ((ElementRule) rule).operation();
        if (operation instanceof Remove) return ELEMENT_REMOVE;
        if (operation instanceof Modify) return ELEMENT_MODIFY;
        throw new Failure(Reason.MALFORMED);
    }

    private static void writeOperation(DataOutputStream out, ElementOperation operation) throws IOException {
        if (operation instanceof Remove remove) {
            out.writeBoolean(remove.invisible());
        } else if (operation instanceof Modify modify) {
            writeInteger(out, modify.width());
            writeInteger(out, modify.height());
            writeFloat(out, modify.alpha());
            writeFloat(out, modify.textSize());
            writeString(out, modify.text());
            writeString(out, modify.image());
        }
    }

    private static ElementOperation readOperation(DataInputStream in, int action) throws IOException {
        if (action == ELEMENT_REMOVE) return new Remove(in.readBoolean());
        if (action == ELEMENT_MODIFY) {
            return new Modify(readInteger(in), readInteger(in), readFloat(in), readFloat(in),
                    readString(in), readString(in));
        }
        throw new Failure(Reason.MALFORMED);
    }

    private static void writeInteger(DataOutputStream out, Integer value) throws IOException {
        out.writeBoolean(value != null);
        if (value != null) out.writeInt(value);
    }

    private static Integer readInteger(DataInputStream in) throws IOException {
        return in.readBoolean() ? in.readInt() : null;
    }

    private static void writeFloat(DataOutputStream out, Float value) throws IOException {
        out.writeBoolean(value != null);
        if (value != null) out.writeFloat(value);
    }

    private static Float readFloat(DataInputStream in) throws IOException {
        return in.readBoolean() ? in.readFloat() : null;
    }

    private static void writeString(DataOutputStream out, String value) throws IOException {
        out.writeBoolean(value != null);
        if (value != null) out.writeUTF(value);
    }

    private static String readString(DataInputStream in) throws IOException {
        return in.readBoolean() ? in.readUTF() : null;
    }

    private static void writeText(DataOutputStream out, TextCondition text) throws IOException {
        out.writeBoolean(text != null);
        if (text != null) {
            out.writeUTF(text.mode().name());
            out.writeUTF(text.value());
        }
    }

    private static TextCondition readText(DataInputStream in) throws IOException {
        return in.readBoolean() ? new TextCondition(Mode.valueOf(in.readUTF()), in.readUTF()) : null;
    }

    private static void writeElement(DataOutputStream out, ElementSelector element) throws IOException {
        writeString(out, element.viewClass());
        writeString(out, element.resource());
        writeText(out, element.text());
        writeText(out, element.description());
        List<Integer> path = element.path();
        out.writeByte(path == null ? 0 : path.size());
        if (path != null) for (int index : path) out.writeShort(index);
        writeString(out, element.parentClass());
    }

    private static ElementSelector readElement(DataInputStream in) throws IOException {
        String type = readString(in);
        String resource = readString(in);
        TextCondition text = readText(in);
        TextCondition description = readText(in);
        int count = in.readUnsignedByte();
        List<Integer> path = null;
        if (count != 0) {
            path = new ArrayList<>(count);
            for (int i = 0; i < count; i++) path.add(in.readUnsignedShort());
        }
        return new ElementSelector(type, resource, text, description, path, readString(in));
    }
}
