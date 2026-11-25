package com.gitee.huanminabc.test.nullchain.core;

import com.gitee.huanminabc.jcommon.base.SerializeUtil;
import com.gitee.huanminabc.jcommon.exception.JCommonException;
import com.gitee.huanminabc.nullchain.Null;
import com.gitee.huanminabc.nullchain.common.NullChainException;
import com.gitee.huanminabc.nullchain.core.NullChain;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.NotSerializableException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 结果快照序列化的失败、空值和异步边界契约测试。
 */
public class NullChainSnapshotTest {

    @Test
    public void snapshotShouldRejectNullResultWithNullChainException() {
        JCommonException error = assertThrows(JCommonException.class,
                () -> SerializeUtil.serialize(Null.of((String) null)));

        assertTrue(error.getCause() instanceof NullChainException, String.valueOf(error.getCause()));
    }

    @Test
    public void snapshotShouldPreserveExecutionFailureAndCause() {
        NullChain<String> chain = Null.of("x").map(value -> {
            throw new IllegalStateException("boom");
        });

        JCommonException error = assertThrows(JCommonException.class, () -> SerializeUtil.serialize(chain));

        assertTrue(error.getCause() instanceof NullChainException, String.valueOf(error.getCause()));
        assertTrue(error.getCause().getCause() instanceof IllegalStateException,
                String.valueOf(error.getCause().getCause()));
    }

    @Test
    public void snapshotShouldRejectNonSerializableResult() {
        JCommonException error = assertThrows(JCommonException.class,
                () -> SerializeUtil.serialize(Null.of(new Object())));

        Throwable current = error;
        boolean found = false;
        while (current != null) {
            if (current instanceof NotSerializableException) {
                found = true;
                break;
            }
            current = current.getCause();
        }
        assertTrue(found, "应保留 NotSerializableException，实际: " + error);
    }

    @Test
    public void snapshotShouldRejectPendingAsyncWithoutExecutingTail() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        NullChain<String> chain = Null.of("x")
                .async()
                .then(() -> {
                    started.countDown();
                    try {
                        release.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });

        chain.ifPresent(value -> {
        });
        assertTrue(started.await(2, TimeUnit.SECONDS), "异步节点未启动");

        JCommonException error = assertThrows(JCommonException.class, () -> SerializeUtil.serialize(chain));
        assertTrue(error.getCause() instanceof NullChainException, String.valueOf(error.getCause()));
        assertTrue(error.getCause().getMessage().contains("异步"), error.getCause().getMessage());

        release.countDown();
    }

    @Test
    public void restoredSnapshotShouldReadThenAppendWithoutReplay() {
        byte[] snapshot = SerializeUtil.serialize(Null.of("ab"));
        NullChain<String> restored = SerializeUtil.deserialize(snapshot, NullChain.class);

        assertEquals("ab", restored.get());
        assertEquals("abc", restored.map(value -> value + "c").get());
    }

    @Test
    public void releasedSnapshotsShouldBeReadableAndExtendable() throws Exception {
        assertSnapshotCompatible("/snapshots/null-chain-1.1.10-ab.bin");
        assertSnapshotCompatible("/snapshots/null-chain-1.1.11-ab.bin");
    }

    private void assertSnapshotCompatible(String resource) throws Exception {
        NullChain<String> restored = SerializeUtil.deserialize(readResource(resource), NullChain.class);
        assertEquals("ab", restored.get());
        assertEquals("abc", restored.map(value -> value + "c").get());
    }

    private byte[] readResource(String resource) throws Exception {
        try (InputStream input = getClass().getResourceAsStream(resource)) {
            assertNotNull(input, "缺少测试资源: " + resource);
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[1024];
            int length;
            while ((length = input.read(buffer)) != -1) {
                output.write(buffer, 0, length);
            }
            return output.toByteArray();
        }
    }
}
