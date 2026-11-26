package com.gitee.huanminabc.test.nullchain.task;

import com.gitee.huanminabc.jcommon.file.PathUtil;
import com.gitee.huanminabc.nullchain.Null;
import com.gitee.huanminabc.nullchain.common.NullGroupNfTask;
import com.gitee.huanminabc.nullchain.common.NullGroupTask;
import com.gitee.huanminabc.nullchain.core.NullChain;
import com.gitee.huanminabc.nullchain.task.NullTask;
import com.gitee.huanminabc.nullchain.task.NullTaskFactory;
import com.gitee.huanminabc.nullchain.task.TestTask;
import com.gitee.huanminabc.test.nullchain.utils.TestUtil;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Null 任务功能测试
 * 
 * 测试任务相关的功能，包括：
 * - 单个任务执行
 * - 任务组执行
 * - NF 文件任务
 * - 动态加载任务类
 * 
 * @author huanmin
 * @since 1.1.2
 */
public class NullTaskTest {

    // ========== 单个任务测试 ==========

    @Test
    public void testSingleTask() {
        String input = "123131";
        String result = Null.of(input)
                .task(TestTask.class, "123", false)
                .get();
        assertNotNull(result);
    }

    // ========== 任务组测试 ==========

    @Test
    public void testTaskGroup() {
        String input = "123131";
        NullGroupTask nullGroupTask = NullGroupTask.buildGroup(
                NullGroupTask.task(TestTask.class.getName(), "123213", false),
                NullGroupTask.task(Test2Task.class.getName())
        );
        
        Map<String, Object> result = (Map<String, Object>) Null.of(input)
                .task(nullGroupTask)
                .get();
        
        assertNotNull(result);
        assertFalse(result.isEmpty());
        // 验证任务组返回的结果包含任务结果
        assertTrue(result.containsKey(TestTask.class.getName()) || 
                   result.containsKey(Test2Task.class.getName()));
    }

    @Test
    public void testTaskGroupWithMultipleTasks() {
        String preValue = "123131";
        NullGroupTask nullGroupTask = NullGroupTask.buildGroup(
                NullGroupTask.task(Test1Task.class.getName()),
                NullGroupTask.task(Test2Task.class.getName())
        );

        Map<String, Object> result = (Map<String, Object>) Null.of(preValue)
                .task(nullGroupTask)
                .get();
        
        assertNotNull(result);
        assertFalse(result.isEmpty());
    }

    // ========== NF 文件任务测试 ==========

    @Test
    public void testNfFileTask() {
        String file = TestUtil.resourcePath("nf/student/advanced_examples.nf");
        String input = "123131";
        String result = Null.of(input)
                .nfTask(NullGroupNfTask.taskFile(file))
                .type(String.class)
                .get();
        assertNotNull(result);
    }

    // ========== 动态加载任务类测试 ==========

    @Test
    public void testLoadTaskClass() {
        String preValue = "123131";
        NullGroupTask nullGroupTask = NullGroupTask.buildGroup(
                NullGroupTask.task(Test1Task.class.getName()),
                NullGroupTask.task(Test2Task.class.getName())
        );

        // 第一次执行会按名称加载并注册任务
        Map<String, Object> result1 = (Map<String, Object>) Null.of(preValue)
                .task(nullGroupTask)
                .get();
        assertNotNull(result1);

        // 对已按名称注册的任务执行字节码热更新
        String classPath = Test1Task.class.getName();
        String currentProjectTargetClassAbsolutePath = PathUtil.getCurrentProjectTargetTestClassAbsolutePath(
                classPath.replace(".", "/")) + ".class";
        NullTaskFactory.loadTaskClass(classPath, currentProjectTargetClassAbsolutePath);

        Map<String, Object> result2 = (Map<String, Object>) Null.of(preValue)
                .task(nullGroupTask)
                .get();
        assertNotNull(result2);
        assertEquals("33333333", result2.get(Test1Task.class.getName()));
    }

    @Test
    public void testLoadTaskClassReplacesExistingDynamicTask() {
        String classPath = ReloadableTask.class.getName();
        String currentProjectTargetClassAbsolutePath = PathUtil.getCurrentProjectTargetTestClassAbsolutePath(
                classPath.replace(".", "/")) + ".class";

        NullTaskFactory.loadTaskClass(classPath, currentProjectTargetClassAbsolutePath);
        assertNotNull(NullTaskFactory.getTask(classPath));
        assertEquals("reloaded", Null.of("123131").task(classPath).get());

        // 再次加载同名字节码允许替换已有动态任务
        NullTaskFactory.loadTaskClass(classPath, currentProjectTargetClassAbsolutePath);
        assertEquals("reloaded", Null.of("123131").task(classPath).get());
    }

    /**
     * 动态加载测试使用的任务类。
     */
    public static class ReloadableTask implements NullTask<String, String> {
        @Override
        public String run(String preValue, NullChain<?>[] params, Map<String, Object> context) {
            return "reloaded";
        }
    }

    // ========== 任务参数测试 ==========

    @Test
    public void testTaskWithParams() {
        String input = "test";
        String result = Null.of(input)
                .task(TestTask.class, "param1", false)
                .get();
        assertNotNull(result);
    }

    @Test
    public void testTaskWithNullInput() {
        String result = Null.of((String) null)
                .task(TestTask.class, "param")
                .orElse("default");
        assertEquals("default", result);
    }
}
