package com.gitee.huanminabc.nullchain.rpc.filters;

import org.apache.dubbo.common.URL;
import org.apache.dubbo.common.compact.Dubbo2CompactUtils;
import org.apache.dubbo.common.extension.ExtensionLoader;
import org.apache.dubbo.rpc.AppResponse;
import org.apache.dubbo.rpc.Filter;
import org.apache.dubbo.rpc.Invocation;
import org.apache.dubbo.rpc.Invoker;
import org.apache.dubbo.rpc.Result;
import org.apache.dubbo.rpc.RpcException;
import org.apache.dubbo.rpc.RpcInvocation;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 定向验证 ProviderConsumerDubboNullCheckFilter 的 SPI 兼容性(旧短名/新资源),
 * 激活链去重以及参数拦截行为。不启动任何 RPC 服务。
 */
class ProviderConsumerDubboNullCheckFilterTest {

    private static final String EXTENSION_NAME = "providerconsumerdubbonullcheck";

    private final ProviderConsumerDubboNullCheckFilter filter = new ProviderConsumerDubboNullCheckFilter();

    @BeforeAll
    static void reportCompactMode() {
        System.out.println("[B5-5] dubbo.compact.enable=" + System.getProperty("dubbo.compact.enable")
                + ", compactEnabled=" + Dubbo2CompactUtils.isEnabled());
    }

    @Test
    void extensionIsLoadableByOriginalShortName() {
        Filter extension = ExtensionLoader.getExtensionLoader(Filter.class).getExtension(EXTENSION_NAME);

        assertTrue(extension instanceof ProviderConsumerDubboNullCheckFilter,
                "短名 " + EXTENSION_NAME + " 应解析到 ProviderConsumerDubboNullCheckFilter, 实际: "
                        + (extension == null ? "null" : extension.getClass().getName()));
    }

    @Test
    void activatedExactlyOnceForConsumerSide() {
        assertActivatedExactlyOnce("consumer");
    }

    @Test
    void activatedExactlyOnceForProviderSide() {
        assertActivatedExactlyOnce("provider");
    }

    @Test
    void throwsRpcExceptionWhenArgumentIsNull() {
        RecordingInvoker invoker = new RecordingInvoker(new AppResponse("ok"));
        RpcInvocation invocation = invocation("a", null);

        RpcException exception = assertThrows(RpcException.class, () -> filter.invoke(invoker, invocation));

        String message = exception.getMessage();
        assertTrue(message.startsWith(SampleService.class.getName() + ".hello("),
                "异常信息应包含接口和方法, 实际: " + message);
        assertTrue(message.endsWith("第1个参数为空, 已被拦截!"), "异常信息应指明空参数下标, 实际: " + message);
        assertNull(invoker.lastInvocation.get(), "空参数被拦截时不应继续调用后续 Invoker");
    }

    @Test
    void throwsRpcExceptionWhenArgumentIsEmptyString() {
        RecordingInvoker invoker = new RecordingInvoker(new AppResponse("ok"));
        RpcInvocation invocation = invocation("", "b");

        RpcException exception = assertThrows(RpcException.class, () -> filter.invoke(invoker, invocation));

        assertTrue(exception.getMessage().endsWith("第0个参数为空, 已被拦截!"),
                "空字符串也应被拦截, 实际: " + exception.getMessage());
        assertNull(invoker.lastInvocation.get(), "空参数被拦截时不应继续调用后续 Invoker");
    }

    @Test
    void forwardsInvocationAndReturnsOriginalResult() {
        AppResponse expected = new AppResponse("ok");
        RecordingInvoker invoker = new RecordingInvoker(expected);
        RpcInvocation invocation = invocation("a", "b");

        Result actual = filter.invoke(invoker, invocation);

        assertSame(expected, actual, "正常参数应原样返回下游 Invoker 的 Result");
        assertEquals("ok", actual.getValue());
        assertSame(invocation, invoker.lastInvocation.get(), "正常参数应转发原始 Invocation");
    }

    private void assertActivatedExactlyOnce(String side) {
        URL url = URL.valueOf("dubbo://127.0.0.1:20880/test?side=" + side);

        List<Filter> filters = ExtensionLoader.getExtensionLoader(Filter.class)
                .getActivateExtension(url, (String[]) null, side);
        List<Filter> matched = filters.stream()
                .filter(item -> item instanceof ProviderConsumerDubboNullCheckFilter)
                .collect(Collectors.toList());

        assertEquals(1, matched.size(),
                "side=" + side + " 下该 Filter 应恰好激活一次, 实际 " + matched.size() + " 次, 全部激活链: " + filters);
    }

    private static RpcInvocation invocation(Object... arguments) {
        RpcInvocation invocation = new RpcInvocation();
        invocation.setMethodName("hello");
        invocation.setParameterTypes(new Class<?>[]{String.class, String.class});
        invocation.setArguments(arguments);
        return invocation;
    }

    interface SampleService {
        String hello(String first, String second);
    }

    private static final class RecordingInvoker implements Invoker<SampleService> {
        private final Result result;
        private final AtomicReference<Invocation> lastInvocation = new AtomicReference<>();

        private RecordingInvoker(Result result) {
            this.result = result;
        }

        @Override
        public Class<SampleService> getInterface() {
            return SampleService.class;
        }

        @Override
        public Result invoke(Invocation invocation) throws RpcException {
            lastInvocation.set(invocation);
            return result;
        }

        @Override
        public URL getUrl() {
            return URL.valueOf("dubbo://127.0.0.1:20880/test");
        }

        @Override
        public boolean isAvailable() {
            return true;
        }

        @Override
        public void destroy() {
        }
    }
}
