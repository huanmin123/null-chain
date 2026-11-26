package com.gitee.huanminabc.test.nullchain.nf;

import com.gitee.huanminabc.nullchain.language.NfMain;
import com.gitee.huanminabc.nullchain.language.NfSyntaxException;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * N1：退出与返回语义。
 */
@Slf4j
public class NfControlFlowSemanticsTest {

    @Test
    @DisplayName("break 立即停止同分支剩余语句")
    public void testBreakStopsBranchImmediately() {
        String script =
            "Integer count = 0\n" +
            "for i in 1..3 {\n" +
            "    if i == 2 {\n" +
            "        break\n" +
            "        count = count + 100\n" +
            "    }\n" +
            "    count = count + i\n" +
            "}\n" +
            "export count";

        Object result = NfMain.run(script, log, null);
        assertEquals(1, result);
    }

    @Test
    @DisplayName("break 穿透嵌套 if 后由最近循环消费")
    public void testBreakThroughNestedIf() {
        String script =
            "Integer count = 0\n" +
            "for i in 1..3 {\n" +
            "    if i == 2 {\n" +
            "        if true {\n" +
            "            break\n" +
            "            count = count + 1000\n" +
            "        }\n" +
            "        count = count + 100\n" +
            "    }\n" +
            "    count = count + i\n" +
            "}\n" +
            "export count";

        Object result = NfMain.run(script, log, null);
        assertEquals(1, result);
    }

    @Test
    @DisplayName("do-while 的 break 不执行后置条件")
    public void testDoWhileBreakSkipsCondition() {
        String script =
            "Integer count = 0\n" +
            "Integer i = 1\n" +
            "do {\n" +
            "    count = count + 1\n" +
            "    break\n" +
            "    count = count + 100\n" +
            "} while i < 3\n" +
            "export count";

        Object result = NfMain.run(script, log, null);
        assertEquals(1, result);
    }

    @Test
    @DisplayName("裸 return 立即退出函数")
    public void testBareReturnExitsFunction() {
        String script =
            "fun check(Boolean ready) Integer {\n" +
            "    if ready == false {\n" +
            "        return\n" +
            "    }\n" +
            "    return 1\n" +
            "}\n" +
            "export check(false)";

        Object result = NfMain.run(script, log, null);
        assertNull(result);
    }

    @Test
    @DisplayName("Lambda 裸 return 立即退出")
    public void testLambdaBareReturnExits() {
        String script =
            "Fun<Integer : Integer> check = (x) -> {\n" +
            "    if x > 0 {\n" +
            "        return\n" +
            "    }\n" +
            "    return 1\n" +
            "}\n" +
            "export check(1)";

        Object result = NfMain.run(script, log, null);
        assertNull(result);
    }

    @Test
    @DisplayName("Java 回调中的 Lambda 裸 return 立即退出")
    public void testLambdaBareReturnThroughJavaCallback() {
        String script =
            "import type com.gitee.huanminabc.test.nullchain.nf.LambdaTestUtils\n" +
            "Fun<Integer : Integer> check = (x) -> {\n" +
            "    if x > 0 {\n" +
            "        return\n" +
            "    }\n" +
            "    return 1\n" +
            "}\n" +
            "export LambdaTestUtils.applyFunction(check, 1)";

        Object result = NfMain.run(script, log, null);
        assertNull(result);
    }

    @Test
    @DisplayName("Lambda 块结束后继续执行后续语句")
    public void testLambdaContinuesAfterBlock() {
        String script =
            "Fun<Integer : Integer> f = (x) -> {\n" +
            "    if x > 0 {\n" +
            "        Integer y = x + 1\n" +
            "    }\n" +
            "    return x + 2\n" +
            "}\n" +
            "Integer result = f(1)\n" +
            "export result";

        Object result = NfMain.run(script, log, null);
        assertEquals(3, result);
    }

    @Test
    @DisplayName("单值 return null 不再抛裸 NPE")
    public void testReturnNullAllowed() {
        String script =
            "fun empty() String {\n" +
            "    return null\n" +
            "}\n" +
            "export empty()";

        Object result = NfMain.run(script, log, null);
        assertNull(result);
    }

    @Test
    @DisplayName("顶层 return 在解析期报错")
    public void testTopLevelReturnRejected() {
        String script = "return 1\nexport 2";

        NfSyntaxException exception = assertThrows(NfSyntaxException.class,
            () -> NfMain.run(script, log, null));
        assertEquals(Integer.valueOf(1), exception.getLine());
    }

    @Test
    @DisplayName("未执行分支中的顶层 return 同样在解析期报错")
    public void testTopLevelReturnInDeadBranchRejected() {
        String script =
            "if false {\n" +
            "    return 1\n" +
            "}\n" +
            "export 2";

        NfSyntaxException exception = assertThrows(NfSyntaxException.class,
            () -> NfMain.run(script, log, null));
        assertEquals(Integer.valueOf(2), exception.getLine());
    }

    @Test
    @DisplayName("switch 中直接 break 在解析期报错")
    public void testSwitchDirectBreakRejected() {
        String script =
            "Integer x = 1\n" +
            "switch x {\n" +
            "    case 1:\n" +
            "        break\n" +
            "}\n" +
            "export x";

        NfSyntaxException exception = assertThrows(NfSyntaxException.class,
            () -> NfMain.run(script, log, null));
        assertEquals(Integer.valueOf(4), exception.getLine());
        assertTrue(exception.getMessage().contains("switch"), exception.getMessage());
    }

    @Test
    @DisplayName("case 内自有循环的 break 合法")
    public void testBreakInsideCaseOwnLoopAllowed() {
        String script =
            "Integer count = 0\n" +
            "switch 1 {\n" +
            "    case 1:\n" +
            "        for i in 1..3 {\n" +
            "            count = count + 1\n" +
            "            break\n" +
            "            count = count + 100\n" +
            "        }\n" +
            "        count = count + 10\n" +
            "}\n" +
            "export count";

        Object result = NfMain.run(script, log, null);
        assertEquals(11, result);
    }

    @Test
    @DisplayName("switch 在循环内时直接 break 仍然报错，不退化为退出外层循环")
    public void testSwitchDirectBreakInsideLoopRejected() {
        String script =
            "Integer count = 0\n" +
            "for i in 1..3 {\n" +
            "    switch i {\n" +
            "        case 1:\n" +
            "            count = count + 10\n" +
            "            break\n" +
            "    }\n" +
            "    count = count + 1\n" +
            "}\n" +
            "export count";

        NfSyntaxException exception = assertThrows(NfSyntaxException.class,
            () -> NfMain.run(script, log, null));
        assertEquals(Integer.valueOf(6), exception.getLine());
        assertTrue(exception.getMessage().contains("switch"), exception.getMessage());
    }

    @Test
    @DisplayName("循环内 switch 的 case 中经 if 直接 break 仍报错")
    public void testSwitchDirectBreakThroughIfInsideLoopRejected() {
        String script =
            "Integer count = 0\n" +
            "for i in 1..3 {\n" +
            "    switch i {\n" +
            "        case 1:\n" +
            "            if true {\n" +
            "                break\n" +
            "            }\n" +
            "    }\n" +
            "    count = count + 1\n" +
            "}\n" +
            "export count";

        NfSyntaxException exception = assertThrows(NfSyntaxException.class,
            () -> NfMain.run(script, log, null));
        assertEquals(Integer.valueOf(6), exception.getLine());
        assertTrue(exception.getMessage().contains("switch"), exception.getMessage());
    }

    @Test
    @DisplayName("case 内 while 自有循环的 break 合法")
    public void testBreakInsideCaseWhileAllowed() {
        String script =
            "Integer count = 0\n" +
            "switch 1 {\n" +
            "    case 1:\n" +
            "        Integer i = 0\n" +
            "        while i < 3 {\n" +
            "            count = count + 1\n" +
            "            break\n" +
            "            count = count + 100\n" +
            "        }\n" +
            "        count = count + 10\n" +
            "}\n" +
            "export count";

        Object result = NfMain.run(script, log, null);
        assertEquals(11, result);
    }

    @Test
    @DisplayName("case 内 do-while 自有循环的 break 合法")
    public void testBreakInsideCaseDoWhileAllowed() {
        String script =
            "Integer count = 0\n" +
            "switch 1 {\n" +
            "    case 1:\n" +
            "        Integer i = 0\n" +
            "        do {\n" +
            "            count = count + 1\n" +
            "            break\n" +
            "            count = count + 100\n" +
            "        } while i < 3\n" +
            "        count = count + 10\n" +
            "}\n" +
            "export count";

        Object result = NfMain.run(script, log, null);
        assertEquals(11, result);
    }

    @Test
    @DisplayName("循环内定义的 Lambda 中无自有循环的 break 仍受函数边界截断")
    public void testBreakInLambdaInsideLoopRejected() {
        String script =
            "for i in 1..3 {\n" +
            "    Fun<Integer : Integer> f = (x) -> {\n" +
            "        break\n" +
            "        return x\n" +
            "    }\n" +
            "    f(i)\n" +
            "}\n" +
            "export 0";

        NfSyntaxException exception = assertThrows(NfSyntaxException.class,
            () -> NfMain.run(script, log, null));
        assertEquals(Integer.valueOf(3), exception.getLine());
    }

    @Test
    @DisplayName("Lambda 内的 continue 保留既有语义，会跳过外层循环当前轮")
    public void testContinueInsideLambdaKeepsOuterLoopSemantics() {
        String script =
            "Integer count = 0\n" +
            "for i in 1..3 {\n" +
            "    Fun<Integer : Integer> f = (x) -> {\n" +
            "        continue\n" +
            "        return x\n" +
            "    }\n" +
            "    count = count + 1\n" +
            "    f(i)\n" +
            "    count = count + 10\n" +
            "}\n" +
            "export count";

        Object result = NfMain.run(script, log, null);
        // 每轮先 +1；Lambda 内 continue 跳过外层循环本轮剩余的 +10
        assertEquals(3, result);
    }

    @Test
    @DisplayName("具名函数内没有自有循环时 continue 在解析期报错")
    public void testContinueInNamedFunctionWithoutOwnLoopRejected() {
        String script =
            "fun skip() Integer {\n" +
            "    continue\n" +
            "    return 1\n" +
            "}\n" +
            "Integer result = skip()\n" +
            "export result";

        NfSyntaxException exception = assertThrows(NfSyntaxException.class,
            () -> NfMain.run(script, log, null));
        assertTrue(exception.getMessage().contains("continue"), exception.getMessage());
        assertEquals(Integer.valueOf(2), exception.getLine());
    }

    @Test
    @DisplayName("顶层 continue 在解析期报错")
    public void testTopLevelContinueRejected() {
        String script =
            "Integer result = 1\n" +
            "continue\n" +
            "export result";

        NfSyntaxException exception = assertThrows(NfSyntaxException.class,
            () -> NfMain.run(script, log, null));
        assertTrue(exception.getMessage().contains("continue"), exception.getMessage());
        assertEquals(Integer.valueOf(2), exception.getLine());
    }

    @Test
    @DisplayName("函数内没有自有循环时 break 在解析期报错")
    public void testBreakInFunctionWithoutOwnLoopRejected() {
        String script =
            "fun f() Integer {\n" +
            "    break\n" +
            "    return 1\n" +
            "}\n" +
            "Integer result = f()\n" +
            "export result";

        NfSyntaxException exception = assertThrows(NfSyntaxException.class,
            () -> NfMain.run(script, log, null));
        assertEquals(Integer.valueOf(2), exception.getLine());
    }

    @Test
    @DisplayName("Lambda 内没有自有循环时 break 在解析期报错")
    public void testBreakInLambdaWithoutOwnLoopRejected() {
        String script =
            "Fun<Integer : Integer> f = (x) -> {\n" +
            "    break\n" +
            "    return x\n" +
            "}\n" +
            "Integer result = f(1)\n" +
            "export result";

        NfSyntaxException exception = assertThrows(NfSyntaxException.class,
            () -> NfMain.run(script, log, null));
        assertEquals(Integer.valueOf(2), exception.getLine());
    }
}
