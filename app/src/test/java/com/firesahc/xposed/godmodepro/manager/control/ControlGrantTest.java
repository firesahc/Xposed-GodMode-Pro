package com.firesahc.xposed.godmodepro.manager.control;

import android.os.IBinder;
import com.firesahc.xposed.godmodepro.ipc.IAuthority;
import org.junit.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.*;

public class ControlGrantTest {
    private static <T> T stub(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }

    @Test public void stopDuringRevisionReadPreventsBothKindsOfGrant() throws Exception {
        for (boolean automatic : new boolean[]{false, true}) {
            var current = new AtomicBoolean(true);
            var waiting = new CountDownLatch(1);
            var resume = new CountDownLatch(1);
            var service = stub(IAuthority.class, (proxy, method, args) -> {
                assertEquals("grantRevision", method.getName());
                waiting.countDown();
                assertTrue(resume.await(5, TimeUnit.SECONDS));
                return 7L;
            });
            var job = new FutureTask<>(() -> assertThrows(IllegalStateException.class,
                    () -> ControlClient.requestGrant(service, "A", automatic, null, null, current::get)));
            new Thread(job).start();
            try {
                assertTrue(waiting.await(5, TimeUnit.SECONDS));
                current.set(false);
            } finally {
                resume.countDown();
            }
            job.get(5, TimeUnit.SECONDS);
        }
    }

    @Test public void conflictDoesNotRepeatOrDropOriginalPickerIdentity() {
        for (boolean automatic : new boolean[]{false, true}) {
            var calls = new ArrayList<String>();
            IBinder original = stub(IBinder.class, (proxy, method, args) -> null);
            IBinder token = stub(IBinder.class, (proxy, method, args) -> null);
            var service = stub(IAuthority.class, (proxy, method, args) -> {
                calls.add(method.getName());
                if (calls.size() == 1) return 17L;
                assertEquals("A", args[0]);
                assertSame(token, args[1]);
                assertEquals(17L, args[2]);
                assertSame(original, args[3]);
                throw new IllegalStateException("conflict");
            });
            assertThrows(IllegalStateException.class,
                    () -> ControlClient.requestGrant(service, "A", automatic, token, original, () -> true));
            assertEquals(List.of("grantRevision", automatic ? "follow" : "select"), calls);
        }
    }
}
