package com.gitee.huanminabc.test.nullchain.nf;

import com.gitee.huanminabc.nullchain.language.NfMain;
import com.gitee.huanminabc.nullchain.language.NfScriptRegistry;
import com.gitee.huanminabc.test.nullchain.task.RunCaptureTask;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * N3：表达式短路、求值顺序、名称边界和普通字符串字面量插值。
 */
@Slf4j
public class NfExpressionEvaluationTest {

    private static final String PROBE_IMPORT =
        "import type com.gitee.huanminabc.test.nullchain.nf.NfExpressionProbe\n";

    @BeforeEach
    public void setUp() {
        NfExpressionProbe.reset();
        NfScriptRegistry.clear();
        RunCaptureTask.reset();
    }

    @AfterEach
    public void tearDown() {
        NfScriptRegistry.clear();
    }

    @Test
    @DisplayName("逻辑运算短路时 NF 函数和被跳过的实参都不执行")
    public void testShortCircuitSkipsNfCallsAndArguments() {
        String script =
            PROBE_IMPORT +
            "fun touch()Boolean {\n" +
            "    return NfExpressionProbe.touch()\n" +
            "}\n" +
            "fun accept(String value)Boolean {\n" +
            "    return true\n" +
            "}\n" +
            "fun mark(String value)Integer {\n" +
            "    return NfExpressionProbe.mark(value)\n" +
            "}\n" +
            "Boolean a = false && touch()\n" +
            "Boolean b = true || touch()\n" +
            "Boolean c = (false and touch()) or true\n" +
            "Boolean d = false && accept(\"arg\")\n" +
            "Boolean e = false && accept(mark(\"arg\"))\n" +
            "if false && touch() {\n" +
            "    NfExpressionProbe.mark(\"branch\")\n" +
            "}\n" +
            "export a + \",\" + b + \",\" + c + \",\" + d + \",\" + e";

        Object result = NfMain.run(script, log, null);

        assertEquals("false,true,true,false,false", result);
        assertEquals(0, NfExpressionProbe.touchCount());
        assertTrue(NfExpressionProbe.events().isEmpty(), NfExpressionProbe.events().toString());
    }

    @Test
    @DisplayName("导入函数、Fun 引用和 Java 回调在短路分支中都不执行")
    public void testShortCircuitSkipsImportedAndCallbackCalls() {
        NfScriptRegistry.registerScript("exprImp",
            PROBE_IMPORT +
            "fun touch()Boolean {\n" +
            "    return NfExpressionProbe.touch()\n" +
            "}\n");

        String script =
            "import nf exprImp as exprImp\n" +
            PROBE_IMPORT +
            "fun callback()Boolean {\n" +
            "    return NfExpressionProbe.callbackAndTrue()\n" +
            "}\n" +
            "Fun ref = callback\n" +
            "NfExpressionProbe probe = new\n" +
            "Boolean a = false && exprImp.touch()\n" +
            "Boolean b = false && ref()\n" +
            "Boolean c = false && probe.apply(ref)\n" +
            "export a + \",\" + b + \",\" + c";

        Object result = NfMain.run(script, log, null);

        assertEquals("false,false,false", result);
        assertEquals(0, NfExpressionProbe.touchCount());
        assertEquals(0, NfExpressionProbe.hostCount());
        assertEquals(0, NfExpressionProbe.callbackCount());
    }

    @Test
    @DisplayName("同级调用和函数实参按源码从左到右求值")
    public void testCallsExecuteLeftToRight() {
        String script =
            PROBE_IMPORT +
            "fun mark(String value)Integer {\n" +
            "    return NfExpressionProbe.mark(value)\n" +
            "}\n" +
            "fun accept(Integer a, Integer b)Integer {\n" +
            "    return a + b\n" +
            "}\n" +
            "NfExpressionProbe probe = new\n" +
            "Integer sum = mark(\"first\") + mark(\"second\")\n" +
            "Integer args = accept(mark(\"third\"), mark(\"fourth\"))\n" +
            "Boolean mixed = probe.add(\"Java\") && mark(\"NF\") == 1\n" +
            "export sum + \"|\" + args + \"|\" + mixed";

        Object result = NfMain.run(script, log, null);

        assertEquals("3|4|false", result);
        assertEquals(Arrays.asList("first", "second", "third", "fourth", "Java", "NF"),
            NfExpressionProbe.events());
    }

    @Test
    @DisplayName("引号内名称和属性链中段不被改写")
    public void testQuotedNamesAndPropertyChainBoundaries() {
        String script =
            "Integer x = 7\n" +
            "String literalGlobal = \"global.x\"\n" +
            "Boolean same = \"global.x\" == \"global.x\"\n" +
            "String literalInstanceof = \"a instanceof String\"\n" +
            "Map outer = new\n" +
            "Map inner = new\n" +
            "inner.put(\"x\", 99)\n" +
            "outer.put(\"global\", inner)\n" +
            "export literalGlobal + \"|\" + same + \"|\" + literalInstanceof + \"|\" + outer.global.x";

        Object result = NfMain.run(script, log, null);

        assertEquals("global.x|true|a instanceof String|99", result);
    }

    @Test
    @DisplayName("导入脚本变量和 global 只在属性链根部读取")
    public void testImportedAndGlobalRoots() {
        NfScriptRegistry.registerScript("exprMath",
            "Integer rate = 7\n" +
            "Map config = new\n" +
            "config.put(\"rate\", 11)\n" +
            "fun size()Integer {\n" +
            "    return 99\n" +
            "}\n");

        String script =
            "import nf exprMath as math\n" +
            "Integer x = 7\n" +
            "Map config = new\n" +
            "config.put(\"rate\", 5)\n" +
            "Map holder = new\n" +
            "Map holderMath = new\n" +
            "holderMath.put(\"rate\", 22)\n" +
            "holder.put(\"math\", holderMath)\n" +
            "String literalRate = \"math.rate\"\n" +
            "String literalGlobal = \"global.x\"\n" +
            "Integer globalX = global.x\n" +
            "Integer directRate = math.rate\n" +
            "Integer nestedRate = holder.math.rate\n" +
            "Integer nestedSize = holder.math.size()\n" +
            "Integer importedSize = math.size()\n" +
            "Integer globalConfig = global.config.rate\n" +
            "Integer importedConfig = math.config.rate\n" +
            "export literalRate + \"|\" + literalGlobal + \"|\" + directRate + \"|\"" +
            " + globalX + \"|\" + nestedRate + \"|\" + nestedSize + \"|\" + importedSize + \"|\"" +
            " + globalConfig + \"|\" + importedConfig";

        Object result = NfMain.run(script, log, null);

        assertEquals("math.rate|global.x|7|7|22|1|99|5|11", result);
    }

    @Test
    @DisplayName("函数调用结果可作为 instanceof 左操作数")
    public void testFunctionResultInstanceof() {
        String script =
            PROBE_IMPORT +
            "fun value()Object {\n" +
            "    return NfExpressionProbe.braced()\n" +
            "}\n" +
            "Boolean stringType = value() instanceof String\n" +
            "Boolean integerType = value() instanceof Integer\n" +
            "export stringType + \",\" + integerType";

        Object result = NfMain.run(script, log, null);

        assertEquals("true,false", result);
    }

    @Test
    @DisplayName("链式方法调用结果可作为 instanceof 左操作数")
    public void testChainedMethodCallInstanceof() {
        String script =
            PROBE_IMPORT +
            "Boolean direct = NfExpressionProbe.braced().trim() instanceof String\n" +
            "Boolean chained = NfExpressionProbe.braced().trim().substring(0) instanceof String\n" +
            "export direct + \",\" + chained";

        Object result = NfMain.run(script, log, null);

        assertEquals("true,true", result);
    }

    @Test
    @DisplayName("标识符内部包含 instanceof 字样时不被误改写")
    public void testInstanceofKeywordInsideIdentifier() {
        String script =
            "Integer xinstanceofString = 7\n" +
            "Integer xinstanceofInteger = 8\n" +
            "export xinstanceofString + \",\" + xinstanceofInteger";

        Object result = NfMain.run(script, log, null);

        assertEquals("7,8", result);
    }

    @Test
    @DisplayName("括号包裹的简单操作数可作为 instanceof 左操作数")
    public void testParenthesizedInstanceofOperand() {
        String script =
            PROBE_IMPORT +
            "fun value()Object {\n" +
            "    return NfExpressionProbe.braced()\n" +
            "}\n" +
            "String text = \"x\"\n" +
            "Boolean variable = (text) instanceof String\n" +
            "Boolean call = (NfExpressionProbe.braced()) instanceof String\n" +
            "Boolean chain = (NfExpressionProbe.braced().trim()) instanceof String\n" +
            "Boolean functionResult = (value()) instanceof String\n" +
            "Boolean arithmetic = (1 + 2) instanceof Integer\n" +
            "Boolean nestedCall = (NfExpressionProbe.wrap(NfExpressionProbe.braced())) instanceof String\n" +
            "Boolean doubleParen = ((NfExpressionProbe.braced())) instanceof String\n" +
            "Boolean operatorCall = (NfExpressionProbe.mark(\"a\") + 1) instanceof Integer\n" +
            "Boolean nestedType = ((1) instanceof Integer) instanceof Boolean\n" +
            "String quoted = \"(x) instanceof String\"\n" +
            "export variable + \",\" + call + \",\" + chain + \",\" + functionResult + \",\"" +
            " + arithmetic + \",\" + nestedCall + \",\" + doubleParen + \",\" + operatorCall + \",\"" +
            " + nestedType + \"|\" + quoted";

        Object result = NfMain.run(script, log, null);

        assertEquals("true,true,true,true,true,true,true,true,true|(x) instanceof String", result);
    }

    @Test
    @DisplayName("无外层括号的嵌套调用及链式调用可作为 instanceof 左操作数")
    public void testNestedCallInstanceofOperandWithoutParentheses() {
        String script =
            PROBE_IMPORT +
            "Boolean nestedCall = NfExpressionProbe.wrap(NfExpressionProbe.braced()) instanceof String\n" +
            "Boolean chainedCall = NfExpressionProbe.wrap(NfExpressionProbe.braced()).trim() instanceof String\n" +
            "Boolean combined = NfExpressionProbe.wrap(NfExpressionProbe.braced()) instanceof String && " +
            "NfExpressionProbe.braced() instanceof String\n" +
            "export nestedCall + \",\" + chainedCall + \",\" + combined";

        Object result = NfMain.run(script, log, null);

        assertEquals("true,true,true", result);
    }

    @Test
    @DisplayName("深层属性链可接收 Fun 引用并回调")
    public void testDeepPropertyChainAcceptsFunReference() {
        String script =
            "Fun<Integer : Integer> ref = (x) -> { return x * 2 }\n" +
            "Integer result = holder.math.apply(ref)\n" +
            "export result";
        Map<String, Object> context = new HashMap<>();
        context.put("holder", new NfExpressionProbe.Holder());

        Object result = NfMain.run(script, log, context);

        assertEquals(10, result);
    }

    @Test
    @DisplayName("深层属性链回调支持嵌套实参和 Lambda 体内嵌套调用")
    public void testDeepPropertyChainCallbackWithNestedArguments() {
        String script =
            PROBE_IMPORT +
            "Fun<Integer : Integer> plusOne = (x) -> { return NfExpressionProbe.add(x, 1) }\n" +
            "Integer direct = plusOne(4)\n" +
            "Integer nestedArgument = holder.math.applyWith(plusOne, NfExpressionProbe.add(1, 2))\n" +
            "Integer nestedExpression = holder.math.applyWith((x) -> { return x * (1 + 1) }, NfExpressionProbe.add(2, 3))\n" +
            "Integer nestedCall = holder.math.applyWith(plusOne, NfExpressionProbe.add(NfExpressionProbe.mark(\"a\"), 1))\n" +
            "export direct + \",\" + nestedArgument + \",\" + nestedExpression + \",\" + nestedCall";
        Map<String, Object> context = new HashMap<>();
        context.put("holder", new NfExpressionProbe.Holder());

        Object result = NfMain.run(script, log, context);

        assertEquals("5,4,10,4", result);
        assertEquals(Collections.singletonList("a"), NfExpressionProbe.events());
    }

    @Test
    @DisplayName("模拟业务流：导入函数、Java 调用、插值和短路的副作用顺序")
    public void testBusinessFlowSideEffectOrder() {
        NfScriptRegistry.registerScript("exprBusiness",
            PROBE_IMPORT +
            "fun tax(Integer amount)Integer {\n" +
            "    NfExpressionProbe.mark(\"tax:\" + amount)\n" +
            "    return amount - 10\n" +
            "}\n" +
            "fun allows(String customer)Boolean {\n" +
            "    NfExpressionProbe.mark(\"allows:\" + customer)\n" +
            "    return true\n" +
            "}\n");

        String script =
            "import nf exprBusiness as pricing\n" +
            PROBE_IMPORT +
            "String customer = \"vip\"\n" +
            "Integer base = NfExpressionProbe.lookup(customer)\n" +
            "Integer discounted = base - 10\n" +
            "Integer taxed = pricing.tax(discounted)\n" +
            "String label = \"customer={customer},total={taxed}\"\n" +
            "Integer saved = NfExpressionProbe.save(label, taxed)\n" +
            "Boolean eligible = NfExpressionProbe.eligible(taxed) && pricing.allows(customer)\n" +
            "Boolean skipped = false && pricing.allows(\"skip\")\n" +
            "export label + \"|\" + saved + \"|\" + eligible + \"|\" + skipped";

        Object result = NfMain.run(script, log, null);

        assertEquals("customer=vip,total=80|80|true|false", result);
        assertEquals(Arrays.asList(
            "lookup:vip",
            "tax:90",
            "save:customer=vip,total=80:80",
            "eligible:80",
            "allows:vip"
        ), NfExpressionProbe.events());
    }

    @Test
    @DisplayName("赋值、var 和 export 中的字面量占位符按源码顺序求值")
    public void testLiteralInterpolationOrderInAssignments() {
        String script =
            PROBE_IMPORT +
            "fun mark(String value)Integer {\n" +
            "    return NfExpressionProbe.mark(value)\n" +
            "}\n" +
            "String assigned = mark(\"a\") + \"|{mark('p')}\"\n" +
            "String leading = \"{mark('q')}\" + mark(\"b\")\n" +
            "var autoAssigned = mark(\"c\") + \"|{mark('r')}\"\n" +
            "export mark(\"d\") + \"|{mark('s')}\"";

        Object result = NfMain.run(script, log, null);

        assertEquals("2|2", result);
        assertEquals(Arrays.asList("a", "p", "q", "b", "c", "r", "d", "s"),
            NfExpressionProbe.events());
    }

    @Test
    @DisplayName("普通字符串转义、一次插值和数据字符串跨语句保持")
    public void testLiteralInterpolationAndDataPropagation() {
        String script =
            "import task com.gitee.huanminabc.test.nullchain.task.RunCaptureTask as capture\n" +
            PROBE_IMPORT +
            "fun mark(String value)Integer {\n" +
            "    return NfExpressionProbe.mark(value)\n" +
            "}\n" +
            "String name = \"x\"\n" +
            "String literal = \"a{{b}}c\"\n" +
            "String braced = \"{{name}}\"\n" +
            "String mixed = \"{{{name}}}\"\n" +
            "String templated = \"姓名: {name}\"\n" +
            "String data = NfExpressionProbe.braced()\n" +
            "String fromMap = NfExpressionProbe.bracedMap().values().iterator().next()\n" +
            "String copy = data\n" +
            "var autoCopy = data\n" +
            "String concat = data + \"\"\n" +
            "String inserted = \"值: {data}\"\n" +
            "String twice = \"值: {mark('one')}/{mark('one')}\"\n" +
            "run capture(data, \"{{name}}\", data)\n" +
            "export literal + \"|\" + braced + \"|\" + mixed + \"|\" + templated + \"|\"" +
            " + data + \"|\" + fromMap + \"|\" + copy + \"|\" + autoCopy + \"|\"" +
            " + concat + \"|\" + inserted + \"|\" + twice";

        Object result = NfMain.run(script, log, null);

        assertEquals("a{b}c|{name}|{x}|姓名: x|{name}|{name}|{name}|{name}|{name}|值: {name}|值: 2/2", result);
        assertEquals(Collections.singletonList("one"), NfExpressionProbe.events());
        assertEquals(Arrays.asList("{name}", "{name}", "{name}"), RunCaptureTask.getLastParams());
        assertEquals(String.class, result.getClass());
    }
}
