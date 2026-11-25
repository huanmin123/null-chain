package com.gitee.huanminabc.test.nullchain.core;

import com.gitee.huanminabc.nullchain.Null;
import com.gitee.huanminabc.nullchain.common.NullChainException;
import com.gitee.huanminabc.nullchain.common.NullCollect;
import com.gitee.huanminabc.nullchain.common.NullType;
import com.gitee.huanminabc.nullchain.core.NullChain;
import com.gitee.huanminabc.nullchain.tool.object.SerializeTool;
import com.gitee.huanminabc.test.nullchain.task.RequiredParamTask;
import org.junit.jupiter.api.Test;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * B4-3：collect 可赋值查找、pick 基础类型 setter、NullType 必填/可选与显式 null 校验。
 */
public class NullCollectPickTypeTest {

    @Test
    public void collectShouldPreferExactTypeAndKeepLastSameConcreteType() {
        ArrayList<String> first = new ArrayList<>(Arrays.asList("first"));
        ArrayList<String> last = new ArrayList<>(Arrays.asList("last"));
        LinkedList<String> linked = new LinkedList<>(Arrays.asList("linked"));

        NullCollect collect = Null.of((Object) first)
                .map(value -> (Object) last)
                .map(value -> (Object) linked)
                .collect();

        assertSame(last, collect.get(ArrayList.class).get(), "同一具体类型应保留最后一个");
        assertSame(linked, collect.get(LinkedList.class).get());
        assertFalse(collect.get(ArrayList.class).is());
    }

    @Test
    public void collectShouldFindUniqueAssignableTypeAndReportAmbiguity() {
        LinkedList<String> linked = new LinkedList<>(Arrays.asList("linked"));
        NullCollect unique = Null.of((Object) linked).collect();
        assertSame(linked, unique.get(List.class).get(), "唯一可赋值类型应命中");

        NullCollect ambiguous = Null.of((Object) new ArrayList<String>(Arrays.asList("array")))
                .map(value -> (Object) new LinkedList<String>(Arrays.asList("linked")))
                .collect();
        NullChainException error = assertThrows(NullChainException.class,
                () -> ambiguous.get(List.class));
        assertTrue(error.getMessage().contains("ArrayList"), error.getMessage());
        assertTrue(error.getMessage().contains("LinkedList"), error.getMessage());

        assertTrue(ambiguous.get(Map.class).is(), "无命中应返回空链");
    }

    @Test
    public void collectAfterGetShouldStillFindStoredValue() {
        ArrayList<String> value = new ArrayList<>(Arrays.asList("value"));
        NullCollect collect = Null.of((Object) value).collect();

        assertEquals(value, collect.get(List.class).get());
        NullCollect afterGet = collect.get(List.class).collect();
        assertSame(value, afterGet.get(ArrayList.class).get());
        assertSame(value, afterGet.get(List.class).get());
    }

    @Test
    public void pickShouldWritePrimitiveSetter() {
        PrimitiveBean source = new PrimitiveBean();
        source.setAge(7);
        source.setName("source");

        PrimitiveBean result = Null.of(source).pick(PrimitiveBean::getAge).get();

        assertEquals(7, result.getAge());
        assertNull(result.getName(), "未选择的字段保持默认值");
    }

    @Test
    public void nullTypeShouldRejectMissingRequiredEvenWhenContextNotEmpty() {
        Map<String, Object> context = new HashMap<>();
        context.put("prior", "value");

        NullChainException error = assertThrows(NullChainException.class,
                () -> NullType.params(2, String.class, Integer.class)
                        .checkType(new Object[]{"only"}, context));
        assertTrue(error.getMessage().contains("缺少必填参数"), error.getMessage());
    }

    @Test
    public void nullTypeShouldRejectTypedExplicitNullWithoutNpe() {
        NullChainException error = assertThrows(NullChainException.class,
                () -> NullType.params(1, Boolean.class)
                        .checkType(new Object[]{null}, new HashMap<>()));
        assertTrue(error.getMessage().contains("null"), error.getMessage());
    }

    @Test
    public void nullTypeShouldApplyDefaultAndAcceptListImplementation() {
        Map<String, Object> context = new HashMap<>();
        NullType.params(0, NullType.of("open", true, Boolean.class))
                .checkType(new Object[0], context);
        assertEquals(Boolean.TRUE, context.get("open"));

        Map<String, Object> listContext = new HashMap<>();
        NullType.params(1, List.class)
                .checkType(new Object[]{new ArrayList<String>()}, listContext);
        assertTrue(listContext.isEmpty());
    }

    @Test
    public void javaTaskShouldRejectMissingRequiredBeforeInitOrRun() {
        RequiredParamTask.reset();
        assertThrows(NullChainException.class,
                () -> Null.of("x").task(RequiredParamTask.class).get());
        assertEquals(0, RequiredParamTask.INIT_COUNT.get(), "校验失败不应执行 init");
        assertEquals(0, RequiredParamTask.RUN_COUNT.get(), "校验失败不应执行 run");

        RequiredParamTask.reset();
        assertEquals("v:default-value",
                Null.of("x").task(RequiredParamTask.class, "v").get(),
                "省略可选参数应使用默认值");
        assertEquals(1, RequiredParamTask.INIT_COUNT.get());
        assertEquals(1, RequiredParamTask.RUN_COUNT.get());
    }

    @Test
    public void serializeToolShouldUseDefaultOpenAndRejectExplicitNull() {
        Serializable badOuter = new BadOuter();
        NullChainException defaultError = assertThrows(NullChainException.class,
                () -> Null.of(badOuter).tool(SerializeTool.class).get());
        assertTrue(causeChainContains(defaultError, "BadInner"), describeCauseChain(defaultError));

        assertThrows(NullChainException.class,
                () -> Null.of((Serializable) "text").tool(SerializeTool.class, (Object) null).get(),
                "受类型约束的显式 null 应在参数校验时报错");

        byte[] bytes = Null.of((Serializable) "text").tool(SerializeTool.class, false).get();
        assertNotNull(bytes);
        assertTrue(bytes.length > 0);
    }

    private static boolean causeChainContains(Throwable error, String text) {
        for (Throwable current = error; current != null; current = current.getCause()) {
            if (current.getMessage() != null && current.getMessage().contains(text)) {
                return true;
            }
        }
        return false;
    }

    private static String describeCauseChain(Throwable error) {
        StringBuilder builder = new StringBuilder();
        for (Throwable current = error; current != null; current = current.getCause()) {
            builder.append(current).append('\n');
        }
        return builder.toString();
    }

    public static class PrimitiveBean {
        private int age;
        private String name;

        public PrimitiveBean() {
        }

        public int getAge() {
            return age;
        }

        public void setAge(int age) {
            this.age = age;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    public static class BadOuter implements Serializable {
        private static final long serialVersionUID = 1L;
        private BadInner inner = new BadInner();

        public static class BadInner {
        }
    }
}
