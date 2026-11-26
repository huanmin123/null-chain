package com.gitee.huanminabc.nullchain.language;

import com.gitee.huanminabc.nullchain.language.internal.FunDefInfo;
import com.gitee.huanminabc.nullchain.language.internal.FunRefInfo;
import com.gitee.huanminabc.nullchain.language.internal.NfContext;
import com.gitee.huanminabc.nullchain.language.internal.NfContextScope;
import com.gitee.huanminabc.nullchain.language.internal.NfVariableInfo;
import com.gitee.huanminabc.nullchain.language.syntaxNode.linenode.EchoSyntaxNode;
import com.gitee.huanminabc.nullchain.language.syntaxNode.linenode.FunCallSyntaxNode;
import com.gitee.huanminabc.nullchain.language.token.Token;
import com.gitee.huanminabc.nullchain.language.token.TokenType;
import com.gitee.huanminabc.nullchain.language.NfToken;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.jexl3.JexlBuilder;
import org.apache.commons.jexl3.JexlContext;
import org.apache.commons.jexl3.JexlEngine;
import org.apache.commons.jexl3.JexlExpression;
import org.apache.commons.jexl3.MapContext;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * 懒得自己写算术表达式解析器, 直接用现成的, 后期有时间再自己写
 * 表达式计算器  2 * (3 + 4)
 * <p>
 * JexlEngine有缺陷就是第一次加载的太慢了, 如果自己写就没有这个问题, 其实也不怎么影响
 */

/**
 * @author huanmin
 * @date 2024/11/22
 */
@Slf4j
public class NfCalculator {
    /**
     * 普通引号字面量的惰性插值器变量名。表达式到达该字面量所在位置时才执行
     * 占位符求值，保证同级调用仍按源码从左到右执行。
     */
    public static final String LITERAL_INTERPOLATOR_NAME = "__nf_literal__";

    //第一次加载的时候需要100~200ms 之后就没有影响了
    private final static JexlEngine jexl = new JexlBuilder().create();

    /**
     * 当前表达式上下文中的普通字符串字面量插值器。
     */
    public static final class LiteralInterpolator {
        private final NfContext context;

        public LiteralInterpolator(NfContext context) {
            this.context = context;
        }

        public String interpolate(String literal) {
            return EchoSyntaxNode.replaceLiteralTemplate(literal, context);
        }
    }
    
    /**
     * 全局表达式缓存：缓存编译后的JEXL表达式
     * 使用Caffeine缓存，提供高性能和自动管理能力
     * <p>配置说明：
     * <ul>
     *   <li>maximumSize(10000): 最大容量10000个表达式</li>
     *   <li>expireAfterAccess(1, TimeUnit.HOURS): 1小时未访问自动过期</li>
     *   <li>线程安全：Caffeine自动保证线程安全</li>
     * </ul>
     * </p>
     * <p>设计说明：
     * <ul>
     *   <li>编译后的JEXL表达式是纯语法结构，不包含变量值，可以全局共享</li>
     *   <li>直接使用表达式字符串作为key，Caffeine内部会使用String.hashCode()处理</li>
     *   <li>同一个表达式在不同上下文、不同作用域中都可以复用编译结果</li>
     *   <li>变量值在evaluate时通过JexlContext传入，不影响编译结果</li>
     * </ul>
     * </p>
     * key: 表达式字符串, value: 编译后的表达式对象
     */
    private static final Cache<String, JexlExpression> globalExpressionCache = Caffeine.newBuilder()
        .maximumSize(10000)
        .expireAfterAccess(1, TimeUnit.HOURS)
        .build();
    private static final Cache<String, List<Token>> functionCallTokenCache = Caffeine.newBuilder()
        .maximumSize(5000)
        .expireAfterAccess(1, TimeUnit.HOURS)
        .build();
    /** 按“目标类名#方法名”缓存是否存在可变参数重载，避免每次表达式求值都反射扫描。 */
    private static final Cache<String, Boolean> varargsMethodCache = Caffeine.newBuilder()
        .maximumSize(2048)
        .expireAfterAccess(1, TimeUnit.HOURS)
        .build();

    private static final Map<String, Class<?>> globalClassCache = new ConcurrentHashMap<>();
    /**
     * 当前线程内表达式计算的临时变量作用域栈（外层在前，内层在后）。
     *
     * <p>嵌套函数调用会把内层表达式作为外层表达式的参数再次进入
     * {@link #arithmetic(String, NfContext)}，内层需要能读取外层
     * {@code __fun_call_N} 等临时变量。栈按线程隔离，递归/并发调用互不覆盖。</p>
     */
    private static final ThreadLocal<ArrayDeque<TempVarScope>> TEMP_VAR_SCOPE_STACK =
        new ThreadLocal<ArrayDeque<TempVarScope>>() {
            @Override
            protected ArrayDeque<TempVarScope> initialValue() {
                return new ArrayDeque<>();
            }
        };
    private static final java.util.regex.Pattern INSTANCEOF_PATTERN =
        java.util.regex.Pattern.compile(
            "([A-Za-z_$][\\w$]*(?:\\s*(?:\\.[A-Za-z_$][\\w$]*|\\([^()]*\\)))*)"
                + "(?:(?:\\s+)|(?<=\\)))instanceof\\s*"
                + "([A-Za-z_$][\\w$]*(?:\\.[A-Za-z_$][\\w$]*)*(?:\\[\\])?)");

    /**
     * instanceof 处理结果，包含转换后的表达式和需要的类型类
     */
    private static class InstanceofProcessResult {
        String processedExpression;
        Set<String> requiredTypeNames;

        InstanceofProcessResult(String expr, Set<String> types) {
            this.processedExpression = expr;
            this.requiredTypeNames = types;
        }
    }

    /**
     * JEXL 分层上下文：基础变量视图只读复用，表达式执行过程中的临时变量、导入类型放到 overlay。
     */
    private static class LayeredJexlContext implements JexlContext {
        private final Map<String, Object> baseValues;
        private final Map<String, Object> importedValues;
        private final Map<String, Object> overlayValues = new HashMap<>();

        LayeredJexlContext(Map<String, Object> baseValues, Map<String, Object> importedValues) {
            this.baseValues = baseValues == null ? Collections.emptyMap() : baseValues;
            this.importedValues = importedValues == null ? Collections.emptyMap() : importedValues;
        }

        @Override
        public boolean has(String name) {
            return overlayValues.containsKey(name) || importedValues.containsKey(name) || baseValues.containsKey(name);
        }

        @Override
        public Object get(String name) {
            if (overlayValues.containsKey(name)) {
                return overlayValues.get(name);
            }
            if (importedValues.containsKey(name)) {
                return importedValues.get(name);
            }
            return baseValues.get(name);
        }

        @Override
        public void set(String name, Object value) {
            overlayValues.put(name, value);
        }
    }

    /**
     * 预处理表达式，将 instanceof 转换为 JEXL 支持的语法
     * instanceof 有两层含义：1.判断类型相等 2.判断是否是子类
     * 利用 importMap 中已导入的类型信息，自动解析类型名
     * 例如：value instanceof Integer -> __Integer_Class.isInstance((value))
     * 例如：value instanceof MyClass (已导入) -> __MyClass_Class.isInstance((value))
     * 左操作数允许属性链、方法调用和函数调用结果，且只求值一次。
     *
     * @param expression 原始表达式
     * @param importMap   导入的类型映射表
     * @return 处理结果，包含转换后的表达式和需要的类型名称集合
     */
    private static InstanceofProcessResult preProcessExpression(String expression, Map<String, String> importMap) {
        if (expression == null || expression.isEmpty()) {
            return new InstanceofProcessResult(expression, new java.util.HashSet<>());
        }

        Set<String> requiredTypes = new java.util.HashSet<>();
        // 先处理括号包裹的任意左操作数；词法合并可能去掉括号与 instanceof 之间的空格
        expression = rewriteParenthesizedInstanceof(expression, importMap, requiredTypes);
        // 再处理带调用链的左操作数；正则无法匹配平衡括号，这里按括号配对扫描
        expression = rewriteCallChainInstanceof(expression, importMap, requiredTypes);

        // 匹配 instanceof 表达式：(\w+)\s+instanceof\s+(\S+)
        java.util.regex.Matcher matcher = INSTANCEOF_PATTERN.matcher(expression);
        StringBuffer sb = new StringBuffer();
        boolean[] quoted = markQuotedCharacters(expression);

        while (matcher.find()) {
            // 引号内的 instanceof 是普通文本；链中段的标识符（如 (m).a）也不能
            // 被当成完整左操作数，否则会静默丢弃前缀。
            if (quoted[matcher.start()] || !isRegexOperandStart(expression, matcher.start())) {
                matcher.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(matcher.group(0)));
                continue;
            }

            String operand = matcher.group(1);
            String typeName = matcher.group(2);

            // 解析类型全限定名
            String fullClassName = resolveTypeName(typeName, importMap);

            // 生成类型变量名（避免冲突，使用 __TypeName_Class 格式）
            String typeVarName = "__" + typeName.replace(".", "_") + "_Class";
            requiredTypes.add(typeVarName + "=" + fullClassName);

            // 转换为 JEXL 表达式；isInstance(null) 返回 false，且操作数只求值一次
            String replacement = String.format("%s.isInstance((%s))", typeVarName, operand);
            matcher.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(sb);

        return new InstanceofProcessResult(sb.toString(), requiredTypes);
    }

    /**
     * 把括号包裹的任意左操作数转换为 JEXL 的 isInstance 调用。
     * 支持算术表达式、嵌套调用、多层括号和 lambda 表达式等，括号内文本按原表达式保留；
     * 方法参数列表的左括号不视为操作数起始括号。
     */
    private static String rewriteParenthesizedInstanceof(String expression,
                                                         Map<String, String> importMap,
                                                         Set<String> requiredTypes) {
        if (expression == null || expression.indexOf('(') < 0
            || expression.indexOf("instanceof") < 0) {
            return expression;
        }

        StringBuilder result = new StringBuilder(expression.length() + 32);
        int index = 0;
        char quote = 0;
        while (index < expression.length()) {
            char current = expression.charAt(index);
            if (quote != 0) {
                result.append(current);
                if (current == quote && !isEscaped(expression, index)) {
                    quote = 0;
                }
                index++;
                continue;
            }
            if (current == '\'' || current == '"') {
                quote = current;
                result.append(current);
                index++;
                continue;
            }
            if (current != '(' || !isOperandStart(expression, index)) {
                result.append(current);
                index++;
                continue;
            }

            int close = findMatchingParenthesis(expression, index);
            if (close < 0) {
                result.append(current);
                index++;
                continue;
            }
            // 括号表达式可能继续接属性/方法链：(m).a instanceof T、(id(m)).a instanceof T
            int operandEnd = scanPostfixChainEnd(expression, close + 1);
            int keywordStart = skipWhitespaceForward(expression, operandEnd);
            if (!isInstanceofKeyword(expression, keywordStart)) {
                result.append(current);
                index++;
                continue;
            }
            int typeStart = skipWhitespaceForward(expression, keywordStart + "instanceof".length());
            int typeEnd = parseTypeNameEnd(expression, typeStart);
            if (typeEnd <= typeStart) {
                result.append(current);
                index++;
                continue;
            }

            String operand = expression.substring(index, operandEnd);
            // 先处理操作数内部的括号 instanceof，支持嵌套类型判断
            operand = rewriteParenthesizedInstanceof(operand, importMap, requiredTypes);
            String typeName = expression.substring(typeStart, typeEnd);
            String fullClassName = resolveTypeName(typeName, importMap);
            String typeVarName = "__" + typeName.replace(".", "_") + "_Class";
            requiredTypes.add(typeVarName + "=" + fullClassName);

            result.append(typeVarName).append(".isInstance((").append(operand).append("))");
            index = typeEnd;
        }
        return result.toString();
    }

    /**
     * 把带调用链的左操作数转换为 JEXL 的 isInstance 调用。
     * 正则无法处理嵌套括号，这里按标识符、属性访问和配对括号向后扫描；
     * 只有链中出现调用括号且紧跟 instanceof 时才改写，其余表达式留给正则处理。
     */
    private static String rewriteCallChainInstanceof(String expression,
                                                     Map<String, String> importMap,
                                                     Set<String> requiredTypes) {
        if (expression == null || expression.indexOf("instanceof") < 0) {
            return expression;
        }

        StringBuilder result = new StringBuilder(expression.length() + 32);
        int index = 0;
        char quote = 0;
        while (index < expression.length()) {
            char current = expression.charAt(index);
            if (quote != 0) {
                result.append(current);
                if (current == quote && !isEscaped(expression, index)) {
                    quote = 0;
                }
                index++;
                continue;
            }
            if (current == '\'' || current == '"') {
                quote = current;
                result.append(current);
                index++;
                continue;
            }
            if (!isRootIdentifierStart(expression, index)) {
                result.append(current);
                index++;
                continue;
            }

            int chainEnd = scanCallChainEnd(expression, index);
            if (chainEnd < 0) {
                result.append(current);
                index++;
                continue;
            }
            int keywordStart = skipWhitespaceForward(expression, chainEnd);
            if (!isInstanceofKeyword(expression, keywordStart)) {
                result.append(current);
                index++;
                continue;
            }
            int typeStart = skipWhitespaceForward(expression, keywordStart + "instanceof".length());
            int typeEnd = parseTypeNameEnd(expression, typeStart);
            if (typeEnd <= typeStart) {
                result.append(current);
                index++;
                continue;
            }

            String operand = expression.substring(index, chainEnd);
            // 操作数内部可能还有括号 instanceof 或调用链 instanceof
            operand = rewriteParenthesizedInstanceof(operand, importMap, requiredTypes);
            operand = rewriteCallChainInstanceof(operand, importMap, requiredTypes);
            String typeName = expression.substring(typeStart, typeEnd);
            String fullClassName = resolveTypeName(typeName, importMap);
            String typeVarName = "__" + typeName.replace(".", "_") + "_Class";
            requiredTypes.add(typeVarName + "=" + fullClassName);

            result.append(typeVarName).append(".isInstance((").append(operand).append("))");
            index = typeEnd;
        }
        return result.toString();
    }

    /**
     * 标识符是否位于属性链根部，避免从链中段或较长标识符内部开始解析。
     */
    private static boolean isRootIdentifierStart(String expression, int index) {
        if (!Character.isJavaIdentifierStart(expression.charAt(index))) {
            return false;
        }
        if (index == 0) {
            return true;
        }
        char previous = expression.charAt(index - 1);
        return previous != '.' && !Character.isJavaIdentifierPart(previous);
    }

    /**
     * 正则兜底只接受完整左操作数的根部，避免把 {@code (m).a}、{@code f().a}
     * 的后缀匹配成独立的 {@code a instanceof T}。
     */
    private static boolean isRegexOperandStart(String expression, int index) {
        if (!isRootIdentifierStart(expression, index)) {
            return false;
        }
        int cursor = index - 1;
        while (cursor >= 0 && Character.isWhitespace(expression.charAt(cursor))) {
            cursor--;
        }
        if (cursor < 0) {
            return true;
        }
        char previous = expression.charAt(cursor);
        return previous != ')' && previous != ']' && previous != '}';
    }

    /**
     * 扫描从 index 开始的调用链，返回链尾位置；链中至少包含一次调用括号，
     * 否则返回 -1，交由普通 instanceof 正则处理。
     */
    private static int scanCallChainEnd(String expression, int index) {
        int cursor = scanIdentifierEnd(expression, index);
        boolean hasCall = false;
        while (true) {
            int next = skipWhitespaceForward(expression, cursor);
            if (next < expression.length() && expression.charAt(next) == '.') {
                int identifierStart = skipWhitespaceForward(expression, next + 1);
                if (identifierStart >= expression.length()
                    || !Character.isJavaIdentifierStart(expression.charAt(identifierStart))) {
                    break;
                }
                cursor = scanIdentifierEnd(expression, identifierStart);
                continue;
            }
            if (next < expression.length() && expression.charAt(next) == '(') {
                int close = findMatchingParenthesis(expression, next);
                if (close < 0) {
                    break;
                }
                hasCall = true;
                cursor = close + 1;
                continue;
            }
            break;
        }
        return hasCall ? cursor : -1;
    }

    /**
     * 从括号表达式结束位置扫描后续属性/方法链，例如 {@code (m).a}、
     * {@code (id(m)).a().b}。没有后缀时返回原起点。
     */
    private static int scanPostfixChainEnd(String expression, int start) {
        int cursor = start;
        while (true) {
            int next = skipWhitespaceForward(expression, cursor);
            if (next < expression.length() && expression.charAt(next) == '.') {
                int identifierStart = skipWhitespaceForward(expression, next + 1);
                if (identifierStart >= expression.length()
                    || !Character.isJavaIdentifierStart(expression.charAt(identifierStart))) {
                    break;
                }
                cursor = scanIdentifierEnd(expression, identifierStart);
                continue;
            }
            if (next < expression.length() && expression.charAt(next) == '(') {
                int close = findMatchingParenthesis(expression, next);
                if (close < 0) {
                    break;
                }
                cursor = close + 1;
                continue;
            }
            break;
        }
        return cursor;
    }

    private static int scanIdentifierEnd(String expression, int start) {
        int cursor = start + 1;
        while (cursor < expression.length()
            && Character.isJavaIdentifierPart(expression.charAt(cursor))) {
            cursor++;
        }
        return cursor;
    }

    /**
     * 判断左括号是否位于操作数起始位置，排除方法名后的参数列表。
     */
    private static boolean isOperandStart(String expression, int openIndex) {
        int cursor = openIndex - 1;
        while (cursor >= 0 && Character.isWhitespace(expression.charAt(cursor))) {
            cursor--;
        }
        if (cursor < 0) {
            return true;
        }
        char previous = expression.charAt(cursor);
        return !Character.isJavaIdentifierPart(previous) && previous != ')' && previous != ']';
    }

    /**
     * 查找与 openIndex 匹配的右括号，忽略引号内的括号。
     */
    private static int findMatchingParenthesis(String expression, int openIndex) {
        int depth = 0;
        char quote = 0;
        for (int i = openIndex; i < expression.length(); i++) {
            char current = expression.charAt(i);
            if (quote != 0) {
                if (current == quote && !isEscaped(expression, i)) {
                    quote = 0;
                }
                continue;
            }
            if (current == '\'' || current == '"') {
                quote = current;
                continue;
            }
            if (current == '(') {
                depth++;
            } else if (current == ')') {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        return -1;
    }

    private static boolean isInstanceofKeyword(String expression, int index) {
        String keyword = "instanceof";
        if (index < 0 || index + keyword.length() > expression.length()) {
            return false;
        }
        return expression.regionMatches(index, keyword, 0, keyword.length());
    }

    private static int parseTypeNameEnd(String expression, int start) {
        if (start >= expression.length()
            || !Character.isJavaIdentifierStart(expression.charAt(start))) {
            return -1;
        }
        int cursor = start + 1;
        while (cursor < expression.length()
            && Character.isJavaIdentifierPart(expression.charAt(cursor))) {
            cursor++;
        }
        while (cursor + 1 < expression.length()
            && expression.charAt(cursor) == '.'
            && Character.isJavaIdentifierStart(expression.charAt(cursor + 1))) {
            cursor += 2;
            while (cursor < expression.length()
                && Character.isJavaIdentifierPart(expression.charAt(cursor))) {
                cursor++;
            }
        }
        if (cursor + 1 < expression.length()
            && expression.charAt(cursor) == '['
            && expression.charAt(cursor + 1) == ']') {
            cursor += 2;
        }
        return cursor;
    }

    /**
     * 标记表达式中的引号字符位置，包含引号本身和转义字符。
     * 名称改写和 instanceof 转换只处理未标记区间。
     */
    private static boolean[] markQuotedCharacters(String expression) {
        boolean[] quoted = new boolean[expression.length()];
        char quote = 0;
        for (int i = 0; i < expression.length(); i++) {
            char current = expression.charAt(i);
            if (quote != 0) {
                quoted[i] = true;
                if (current == quote && !isEscaped(expression, i)) {
                    quote = 0;
                }
            } else if (current == '\'' || current == '"') {
                quote = current;
                quoted[i] = true;
            }
        }
        return quoted;
    }

    /**
     * 解析类型名，返回完整的类路径
     * 优先级：importMap 中的导入 > 全限定名 > java.lang 包
     *
     * @param typeName   类型名称（可能是短名称或全限定名）
     * @param importMap  导入的类型映射表
     * @return 完整的类路径
     */
    private static String resolveTypeName(String typeName, Map<String, String> importMap) {
        // 1. 如果是全限定名（包含 .），直接返回
        if (typeName.contains(".")) {
            return typeName;
        }

        // 2. 在 importMap 中查找
        if (importMap != null && importMap.containsKey(typeName)) {
            return importMap.get(typeName);
        }

        // 3. 默认为 java.lang 包中的类型
        return "java.lang." + typeName;
    }

    public static Object arithmetic(String expression, Map<String, Object> params) {
        JexlContext context = new MapContext();
        if (params != null) {
            for (Map.Entry<String, Object> entry : params.entrySet()) {
                context.set(entry.getKey(), entry.getValue());
            }
        }
        return jexl.createExpression(expression).evaluate(context);
    }

    public static Object arithmetic(String expression, NfContext nfContext) {
        if (nfContext == null) {
            throw new NfException("nfContext为null，无法计算表达式: " + expression);
        }

        //检查超时（表达式计算前检查，防止复杂表达式长时间执行）
        nfContext.checkTimeout();
        
        //获取当前作用域
        NfContextScope currentScope = nfContext.getCurrentScope();
        //检查当前作用域是否为null
        if (currentScope == null) {
            throw new NfException("当前作用域为null，无法计算表达式: " + expression + "，currentScopeId: " + nfContext.getCurrentScopeId());
        }
        JexlContext context = new LayeredJexlContext(
            nfContext.getVisibleVariables(),
            nfContext.getResolvedImportValues(NfCalculator::resolveClass)
        );
        context.set(LITERAL_INTERPOLATOR_NAME, new LiteralInterpolator(nfContext));

        // 特殊处理：如果表达式只是单个标识符，检查是否是函数引用变量
        // 函数引用变量不能参与表达式计算，只能作为参数传递
        String trimmedExpression = expression.trim();
        if (isValidIdentifier(trimmedExpression)) {
            // 函数引用变量按词法作用域解析，不读取其他函数的局部引用
            FunRefInfo visibleFunRef = nfContext.getVisibleFunRef(trimmedExpression);
            if (visibleFunRef != null) {
                // 直接返回函数引用对象，不参与表达式计算
                return visibleFunRef;
            }
            // 检查是否是已定义的函数（函数名也可以作为函数引用使用）
            if (!nfContext.hasVisibleFunctionReference(trimmedExpression)
                && nfContext.hasFunction(trimmedExpression)) {
                // 创建函数引用并返回
                FunDefInfo funDef = nfContext.getFunction(trimmedExpression);
                return FunRefInfo.createFunRef(
                    trimmedExpression,
                    funDef,
                    null,  // funTypeInfo
                    nfContext
                );
            }
        }

        //获取类型导入
        Map<String, String> importMap = nfContext.getImportMap();

        // 增加递归深度
        int depth = nfContext.getRecursionDepth();
        nfContext.setRecursionDepth(depth + 1);

        // 每次表达式计算使用独立的临时变量作用域：临时变量名从 1 重新生成，
        // 使同一表达式在不同调用中得到相同的改写结果，从而复用编译缓存；
        // 变量值只存在于本次调用的 JexlContext，递归和并发调用之间互不覆盖。
        TempVarScope tempVarScope = new TempVarScope();
        ArrayDeque<TempVarScope> scopeStack = TEMP_VAR_SCOPE_STACK.get();
        scopeStack.push(tempVarScope);

        try {
            // 预处理表达式中的导入脚本变量访问（脚本名称.变量名）
            String processedExpr = preProcessImportedScriptAccess(expression, nfContext, tempVarScope);

            // 预处理表达式中的全局变量访问（global.xxx）
            processedExpr = preProcessGlobalAccess(processedExpr, nfContext, tempVarScope);

            // 预处理表达式中的函数调用
            processedExpr = preProcessFunctionCalls(processedExpr, nfContext, tempVarScope);

            // 将当前线程上所有外层临时变量添加到 JexlContext 中，内层同名变量覆盖外层；
            // 这样嵌套函数调用在解析参数时可以读取外层的临时变量
            for (Iterator<TempVarScope> iterator = scopeStack.descendingIterator(); iterator.hasNext(); ) {
                TempVarScope scope = iterator.next();
                for (Map.Entry<String, Object> entry : scope.values.entrySet()) {
                    context.set(entry.getKey(), entry.getValue());
                }
            }

            // 预处理表达式，转换 instanceof 等语法（传入 importMap 用于类型解析）
            InstanceofProcessResult processResult = preProcessExpression(processedExpr, importMap);
            String finalExpr = processResult.processedExpression;

            // 将需要的类型类设置到上下文中
            for (String typeDef : processResult.requiredTypeNames) {
                String[] parts = typeDef.split("=", 2);
                String varName = parts[0];
                String className = parts[1];
                context.set(varName, resolveClass(className));
            }

            // 使用全局缓存的表达式对象，避免重复编译
            // 编译后的表达式是纯语法结构，不依赖变量值，可以全局共享
            // 直接使用表达式字符串作为缓存key，Caffeine内部会处理哈希

            JexlExpression cachedExpression = globalExpressionCache.get(finalExpr, jexl::createExpression);
            Object evaluate = cachedExpression.evaluate(context);
//            log.info("finalExpr: {}, evaluate: {}", finalExpr, evaluate);
            return evaluate;
        } catch (NfReturnException e) {
            // return语句需要穿透表达式计算，传播到函数调用处
            throw e;
        } catch (NfTimeoutException e) {
            throw e;
        } catch (Exception e) {
            // JEXL 可能包装惰性调用抛出的控制流异常，优先恢复原始超时/返回信号
            Throwable controlFlow = findControlFlowCause(e);
            if (controlFlow instanceof NfReturnException) {
                throw (NfReturnException) controlFlow;
            }
            if (controlFlow instanceof NfTimeoutException) {
                throw (NfTimeoutException) controlFlow;
            }
            // 记录详细错误信息用于调试
            log.error("表达式计算错误 - 原始表达式: {}, 异常信息: {}", expression, e.getMessage(), e);
            throw new NfException(e, "表达式计算错误: {}, 错误详情: {}", expression, e.getMessage());
        } finally {
            scopeStack.pop();
            if (scopeStack.isEmpty()) {
                TEMP_VAR_SCOPE_STACK.remove();
            }
            // 恢复递归深度
            nfContext.setRecursionDepth(depth);
        }
    }

    /**
     * 预处理表达式中的导入脚本变量访问
     * 识别 `脚本名称.变量名` 模式，从导入脚本的作用域中获取变量值，替换为临时变量
     * 
     * <p>注意：此方法只处理变量访问，函数调用（`脚本名称.函数名()`）由 FunCallSyntaxNode 处理</p>
     *
     * @param expression 原始表达式
     * @param nfContext NF上下文
     * @return 处理后的表达式
     */
    private static String preProcessImportedScriptAccess(String expression, NfContext nfContext,
                                                         TempVarScope tempVarScope) {
        if (expression == null || expression.isEmpty()) {
            return expression;
        }

        return rewriteRootMemberAccess(expression, (scriptName, varName) -> {
            // 只在属性链根位置读取导入脚本变量：math.rate 改写，holder.math.rate 不改写
            if (!nfContext.hasImportedScript(scriptName)) {
                return null;
            }
            NfContextScope scriptScope = nfContext.getImportedScriptScope(scriptName);
            if (scriptScope == null) {
                return null;
            }
            NfVariableInfo varInfo = scriptScope.getVariable(varName);
            if (varInfo == null) {
                return null;
            }
            String tempVarName = tempVarScope.next("__script_" + scriptName + "_" + varName + "_");
            tempVarScope.put(tempVarName, varInfo.getValue());
            return tempVarName;
        });
    }

    /**
     * 预处理表达式中的全局变量访问（global.xxx）
     * 用于在函数内部访问被遮蔽的全局变量
     *
     * 注意：目前仅支持读取，不支持赋值。赋值需要单独使用 assign 语句
     *
     * @param expression 原始表达式
     * @param nfContext NF上下文
     * @return 处理后的表达式
     */
    private static String preProcessGlobalAccess(String expression, NfContext nfContext,
                                                 TempVarScope tempVarScope) {
        if (expression == null || expression.isEmpty()) {
            return expression;
        }

        return rewriteRootMemberAccess(expression, (root, varName) -> {
            // 只在属性链根位置解释 global：global.x 改写，outer.global.x 不改写
            if (!"global".equals(root)) {
                return null;
            }
            NfContextScope globalScope = findGlobalScope(nfContext);
            if (globalScope == null) {
                return null;
            }
            NfVariableInfo varInfo = globalScope.getVariable(varName);
            if (varInfo == null) {
                return null;
            }
            String tempVarName = tempVarScope.next("__global_" + varName + "_");
            tempVarScope.put(tempVarName, varInfo.getValue());
            return tempVarName;
        });
    }

    /**
     * 根标识符.成员访问的替换回调。只对属性链根位置的普通变量读取调用。
     */
    private interface RootMemberResolver {
        String resolve(String root, String member);
    }

    /**
     * 只改写属性链根位置的 `root.member`，跳过引号内的文本、属性链中段和函数调用。
     */
    private static String rewriteRootMemberAccess(String expression, RootMemberResolver resolver) {
        StringBuilder result = new StringBuilder(expression.length());
        int i = 0;
        int length = expression.length();
        while (i < length) {
            char current = expression.charAt(i);
            if (current == '\'' || current == '"') {
                int end = findQuotedEnd(expression, i);
                result.append(expression, i, end + 1);
                i = end + 1;
                continue;
            }
            if (!Character.isJavaIdentifierStart(current)) {
                result.append(current);
                i++;
                continue;
            }

            int rootStart = i;
            i++;
            while (i < length && Character.isJavaIdentifierPart(expression.charAt(i))) {
                i++;
            }
            int rootEnd = i;

            int dotIndex = skipWhitespaceForward(expression, i);
            if (dotIndex < length && expression.charAt(dotIndex) == '.' && isRootPosition(expression, rootStart)) {
                int memberStart = skipWhitespaceForward(expression, dotIndex + 1);
                if (memberStart < length && Character.isJavaIdentifierStart(expression.charAt(memberStart))) {
                    int memberEnd = memberStart + 1;
                    while (memberEnd < length && Character.isJavaIdentifierPart(expression.charAt(memberEnd))) {
                        memberEnd++;
                    }
                    int afterMember = skipWhitespaceForward(expression, memberEnd);
                    boolean functionCall = afterMember < length && expression.charAt(afterMember) == '(';
                    if (!functionCall) {
                        String replacement = resolver.resolve(
                            expression.substring(rootStart, rootEnd),
                            expression.substring(memberStart, memberEnd));
                        if (replacement != null) {
                            result.append(replacement);
                            i = memberEnd;
                            continue;
                        }
                    }
                }
            }

            result.append(expression, rootStart, rootEnd);
        }
        return result.toString();
    }

    private static int findQuotedEnd(String expression, int quoteStart) {
        char quote = expression.charAt(quoteStart);
        for (int i = quoteStart + 1; i < expression.length(); i++) {
            if (expression.charAt(i) == quote && !isEscaped(expression, i)) {
                return i;
            }
        }
        return expression.length() - 1;
    }

    private static int skipWhitespaceForward(String expression, int index) {
        int cursor = index;
        while (cursor < expression.length() && Character.isWhitespace(expression.charAt(cursor))) {
            cursor++;
        }
        return cursor;
    }

    /**
     * 判断标识符是否位于属性链根部。前置字符为点或右括号/右方括号/右大括号时，
     * 该标识符是上一条属性链的成员，不是根。
     */
    private static boolean isRootPosition(String expression, int identifierStart) {
        int cursor = identifierStart - 1;
        while (cursor >= 0 && Character.isWhitespace(expression.charAt(cursor))) {
            cursor--;
        }
        if (cursor < 0) {
            return true;
        }
        char previous = expression.charAt(cursor);
        return previous != '.' && previous != ')' && previous != ']' && previous != '}'
            && !Character.isJavaIdentifierPart(previous);
    }

    /**
     * 查找全局作用域（最顶层作用域）
     *
     * @param nfContext NF上下文
     * @return 全局作用域
     */
    private static NfContextScope findGlobalScope(NfContext nfContext) {
        // 从当前作用域开始向上查找，直到找到没有父作用域的作用域
        NfContextScope scope = nfContext.getCurrentScope();
        while (scope != null) {
            String parentScopeId = scope.getParentScopeId();
            if (parentScopeId == null) {
                // 没有父作用域，这就是全局作用域
                return scope;
            }
            scope = nfContext.getScope(parentScopeId);
        }
        return null;
    }

    /**
     * 预处理表达式中的函数调用
     * 如果表达式中包含函数调用，先执行函数调用，将结果替换为临时变量
     * @param expression 原始表达式
     * @param nfContext NF上下文
     * @return 处理后的表达式
     */
    private static String preProcessFunctionCalls(String expression, NfContext nfContext,
                                                  TempVarScope tempVarScope) {
        if (expression == null || expression.isEmpty()) {
            return expression;
        }

        String currentExpression = expression;
        while (true) {
            // 一次括号栈扫描收集当前表达式的所有最外层调用；外层调用覆盖参数中的内层调用。
            List<FunctionCallInfo> calls = findOutermostFunctionCalls(currentExpression, nfContext);
            if (calls.isEmpty()) {
                return currentExpression;
            }

            StringBuilder rewritten = new StringBuilder(currentExpression.length() + 32);
            int lastEnd = 0;
            for (FunctionCallInfo callInfo : calls) {
                if (callInfo.getStartPos() < lastEnd) {
                    continue;
                }
                PreparedFunctionCall preparedCall = prepareFunctionCall(currentExpression, callInfo);
                if (preparedCall == null) {
                    // 与旧实现一致：保留此前已完成的替换，未准备的调用交给 JEXL 报错
                    rewritten.append(currentExpression, lastEnd, currentExpression.length());
                    return rewritten.toString();
                }
                String tempVarName = tempVarScope.next(callInfo.isScriptCall()
                    ? "__script_fun_call_" : "__fun_call_");
                tempVarScope.put(tempVarName, new DeferredFunctionCall(preparedCall, nfContext));
                rewritten.append(currentExpression, lastEnd, callInfo.getStartPos());
                rewritten.append(tempVarName).append(".get()");
                lastEnd = callInfo.getEndPos();
            }
            rewritten.append(currentExpression, lastEnd, currentExpression.length());
            currentExpression = rewritten.toString();
        }
    }

    /**
     * JEXL 求值到对应节点时才执行的 NF/导入脚本/Java 回调方法。
     */
    public static final class DeferredFunctionCall {
        private final PreparedFunctionCall preparedCall;
        private final NfContext nfContext;

        private DeferredFunctionCall(PreparedFunctionCall preparedCall, NfContext nfContext) {
            this.preparedCall = preparedCall;
            this.nfContext = nfContext;
        }

        public Object get() {
            return executeFunctionCall(preparedCall, nfContext);
        }
    }

    /**
     * 函数调用信息
     */
    private static class FunctionCallInfo {
        private final int startPos;
        private final int endPos;
        private final boolean scriptCall;
        private final String functionName;
        private final String scriptName;

        FunctionCallInfo(int startPos, int endPos, boolean scriptCall, String functionName, String scriptName) {
            this.startPos = startPos;
            this.endPos = endPos;
            this.scriptCall = scriptCall;
            this.functionName = functionName;
            this.scriptName = scriptName;
        }

        int getStartPos() { return startPos; }
        int getEndPos() { return endPos; }
        boolean isScriptCall() { return scriptCall; }
        String getFunctionName() { return functionName; }
        String getScriptName() { return scriptName; }
    }

    private static class PreparedFunctionCall {
        private final FunctionCallInfo callInfo;
        private final String functionCallExpr;
        private final List<Token> tokens;

        private PreparedFunctionCall(FunctionCallInfo callInfo, String functionCallExpr, List<Token> tokens) {
            this.callInfo = callInfo;
            this.functionCallExpr = functionCallExpr;
            this.tokens = tokens;
        }
    }

    /**
     * 查找源码中最靠左的函数调用。外层调用会覆盖其参数中的内层调用，
     * 从而先把完整调用替换为惰性节点，参数中的调用在真正执行时再解析。
     *
     * @param expression 表达式
     * @param nfContext NF上下文
     * @return 函数调用信息，如果没有找到返回null
     */
    /**
     * 收集源码中所有最外层函数调用。内层调用被外层调用包含时不单独替换，
     * 保证“外层调用覆盖内层调用”的现有语义。
     */
    private static List<FunctionCallInfo> findOutermostFunctionCalls(String expression, NfContext nfContext) {
        if (expression == null || expression.isEmpty()
            || expression.indexOf('(') < 0 || expression.indexOf(')') < 0) {
            return Collections.emptyList();
        }

        java.util.ArrayDeque<Integer> parenStack = new java.util.ArrayDeque<>();
        List<FunctionCallInfo> calls = new java.util.ArrayList<>();
        boolean inSingleQuote = false;
        boolean inDoubleQuote = false;

        for (int i = 0; i < expression.length(); i++) {
            char current = expression.charAt(i);
            boolean escaped = isEscaped(expression, i);

            if (inSingleQuote) {
                if (current == '\'' && !escaped) {
                    inSingleQuote = false;
                }
                continue;
            }
            if (inDoubleQuote) {
                if (current == '"' && !escaped) {
                    inDoubleQuote = false;
                }
                continue;
            }
            if (current == '\'' && !escaped) {
                inSingleQuote = true;
                continue;
            }
            if (current == '"' && !escaped) {
                inDoubleQuote = true;
                continue;
            }

            if (current == '(') {
                parenStack.push(i);
                continue;
            }
            if (current != ')' || parenStack.isEmpty()) {
                continue;
            }

            int lparenIndex = parenStack.pop();
            FunctionCallInfo callInfo = resolveFunctionCall(expression, lparenIndex, i + 1, nfContext);
            if (callInfo == null) {
                continue;
            }

            // 内层调用先入栈；外层调用闭合时移除被它包含的调用。
            boolean contained = false;
            for (int j = calls.size() - 1; j >= 0; j--) {
                FunctionCallInfo existing = calls.get(j);
                if (existing.getStartPos() >= callInfo.getStartPos()
                    && existing.getEndPos() <= callInfo.getEndPos()) {
                    calls.remove(j);
                }
            }
            for (FunctionCallInfo existing : calls) {
                if (callInfo.getStartPos() >= existing.getStartPos()
                    && callInfo.getEndPos() <= existing.getEndPos()) {
                    contained = true;
                    break;
                }
            }
            if (!contained) {
                calls.add(callInfo);
            }
        }

        if (calls.isEmpty()) {
            return Collections.emptyList();
        }
        Collections.sort(calls, new java.util.Comparator<FunctionCallInfo>() {
            @Override
            public int compare(FunctionCallInfo left, FunctionCallInfo right) {
                return Integer.compare(left.getStartPos(), right.getStartPos());
            }
        });
        return calls;
    }

    private static FunctionCallInfo resolveFunctionCall(String expression, int lparenIndex, int endPos, NfContext nfContext) {
        int cursor = skipWhitespaceBackward(expression, lparenIndex - 1);
        if (cursor < 0) {
            return null;
        }

        int methodEnd = cursor + 1;
        while (cursor >= 0 && Character.isJavaIdentifierPart(expression.charAt(cursor))) {
            cursor--;
        }
        int methodStart = cursor + 1;
        if (methodStart >= methodEnd || !Character.isJavaIdentifierStart(expression.charAt(methodStart))) {
            return null;
        }

        String methodName = expression.substring(methodStart, methodEnd);
        cursor = skipWhitespaceBackward(expression, cursor);

        if (cursor >= 0 && expression.charAt(cursor) == '.') {
            int targetEnd = cursor;
            cursor = skipWhitespaceBackward(expression, cursor - 1);
            if (cursor < 0) {
                return null;
            }

            int targetIdentifierEnd = cursor + 1;
            while (cursor >= 0 && Character.isJavaIdentifierPart(expression.charAt(cursor))) {
                cursor--;
            }
            int targetStart = cursor + 1;
            if (targetStart >= targetIdentifierEnd || !Character.isJavaIdentifierStart(expression.charAt(targetStart))) {
                return null;
            }
            if (targetIdentifierEnd != targetEnd) {
                return null;
            }

            String targetName = expression.substring(targetStart, targetIdentifierEnd);
            // 只有属性链根部的 math.size() 才解释为导入脚本调用；
            // holder.math.size() 的目标是 holder.math，按普通对象链处理。
            int chainRootStart = findChainRootStart(expression, targetStart);
            boolean singleTarget = chainRootStart == targetStart;
            if (singleTarget && nfContext.hasImportedScript(targetName)) {
                NfContext scriptContext = nfContext.getImportedScriptContext(targetName);
                if (scriptContext != null && scriptContext.hasFunction(methodName)) {
                    return new FunctionCallInfo(targetStart, endPos, true, methodName, targetName);
                }
            }

            int rootEnd = chainRootStart;
            while (rootEnd < expression.length() && Character.isJavaIdentifierPart(expression.charAt(rootEnd))) {
                rootEnd++;
            }
            String rootName = expression.substring(chainRootStart, rootEnd);
            String functionCallExpr = expression.substring(chainRootStart, endPos);
            if (isJavaMethodCallCandidate(functionCallExpr, rootName, nfContext)) {
                String methodPath = expression.substring(chainRootStart, lparenIndex).replaceAll("\\s+", "");
                return new FunctionCallInfo(chainRootStart, endPos, false, methodPath, null);
            }
            return null;
        }

        if (isVisibleCallable(nfContext, methodName)) {
            return new FunctionCallInfo(methodStart, endPos, false, methodName, null);
        }

        return null;
    }

    /**
     * 从属性链中的一个标识符向前找到链根。
     * 例如 holder.math.apply 的 apply 目标为 math 时，返回 holder 的起始位置。
     */
    private static int findChainRootStart(String expression, int identifierStart) {
        int rootStart = identifierStart;
        while (true) {
            int dot = skipWhitespaceBackward(expression, rootStart - 1);
            if (dot < 0 || expression.charAt(dot) != '.') {
                return rootStart;
            }
            int previousEnd = skipWhitespaceBackward(expression, dot - 1);
            if (previousEnd < 0) {
                return rootStart;
            }
            int previousStart = previousEnd;
            while (previousStart >= 0 && Character.isJavaIdentifierPart(expression.charAt(previousStart))) {
                previousStart--;
            }
            previousStart++;
            if (previousStart > previousEnd
                || !Character.isJavaIdentifierStart(expression.charAt(previousStart))) {
                return rootStart;
            }
            rootStart = previousStart;
        }
    }

    private static int skipWhitespaceBackward(String expression, int index) {
        int cursor = index;
        while (cursor >= 0 && Character.isWhitespace(expression.charAt(cursor))) {
            cursor--;
        }
        return cursor;
    }

    private static boolean isEscaped(String expression, int index) {
        int backslashCount = 0;
        int cursor = index - 1;
        while (cursor >= 0 && expression.charAt(cursor) == '\\') {
            backslashCount++;
            cursor--;
        }
        return (backslashCount & 1) == 1;
    }

    private static Throwable findControlFlowCause(Throwable throwable) {
        Throwable current = throwable;
        int guard = 0;
        while (current != null && guard < 32) {
            if (current instanceof NfTimeoutException || current instanceof NfReturnException) {
                return current;
            }
            current = current.getCause();
            guard++;
        }
        return null;
    }

    private static boolean isJavaMethodCallCandidate(String functionCallExpr,
                                                     String rootName, NfContext nfContext) {
        if (nfContext.getImportType(rootName) == null && nfContext.getVariable(rootName) == null) {
            return false;
        }

        return containsLambdaLikeArgument(functionCallExpr, nfContext)
            || hasVarargsMethod(functionCallExpr, rootName, nfContext);
    }

    /**
     * 判断表达式中的 Java 调用目标是否存在可变参数方法。
     *
     * <p>JEXL 对可变参数重载的反射调用可能传入错误类型的数组并抛出
     * {@link ArrayStoreException}。命中可变参数方法时改走
     * {@link FunCallSyntaxNode} 的统一方法选择，由它完成参数适配和方法缓存。</p>
     */
    private static boolean hasVarargsMethod(String functionCallExpr, String rootName,
                                            NfContext nfContext) {
        int lparen = functionCallExpr.indexOf('(');
        if (lparen <= 0) {
            return false;
        }
        String targetPath = functionCallExpr.substring(0, lparen).trim();
        int lastDot = targetPath.lastIndexOf('.');
        if (lastDot <= 0 || lastDot == targetPath.length() - 1) {
            return false;
        }
        String methodName = targetPath.substring(lastDot + 1).trim();
        String targetExpr = targetPath.substring(0, lastDot).trim();
        // 多级属性目标需要运行时属性解析，交给 JEXL 的原路径处理。
        if (!targetExpr.equals(rootName)) {
            return false;
        }

        Class<?> targetClass;
        String importType = nfContext.getImportType(rootName);
        if (importType != null) {
            targetClass = nfContext.getResolvedImportClass(rootName, NfCalculator::resolveClass);
            if (targetClass == null) {
                targetClass = resolveClass(importType);
            }
        } else {
            NfVariableInfo variable = nfContext.getVariable(rootName);
            if (variable == null || variable.getValue() == null) {
                return false;
            }
            targetClass = variable.getValue().getClass();
        }
        if (targetClass == null) {
            return false;
        }

        String cacheKey = targetClass.getName() + "#" + methodName;
        Boolean cached = varargsMethodCache.getIfPresent(cacheKey);
        if (cached != null) {
            return cached;
        }

        boolean detected = false;
        try {
            for (java.lang.reflect.Method method : targetClass.getMethods()) {
                if (method.getName().equals(methodName) && method.isVarArgs()) {
                    detected = true;
                    break;
                }
            }
        } catch (RuntimeException ignored) {
            // 反射不可用时保留 JEXL 原路径，不因探测本身改变脚本结果。
            return false;
        } catch (LinkageError ignored) {
            // 类加载不完整时交由实际调用路径报错。
            return false;
        }
        varargsMethodCache.put(cacheKey, detected);
        return detected;
    }

    private static boolean containsLambdaLikeArgument(String functionCallExpr, NfContext nfContext) {
        List<String> arguments = extractTopLevelArguments(functionCallExpr);
        if (arguments.isEmpty()) {
            return false;
        }

        for (String argument : arguments) {
            String trimmedArgument = argument.trim();
            if (trimmedArgument.isEmpty()) {
                continue;
            }
            if (containsLambdaArrow(trimmedArgument)) {
                return true;
            }
            if (isValidIdentifier(trimmedArgument) && isVisibleCallable(nfContext, trimmedArgument)) {
                return true;
            }
        }

        return false;
    }

    private static List<String> extractTopLevelArguments(String functionCallExpr) {
        List<String> arguments = new java.util.ArrayList<>();
        int argsStart = findArgumentsStart(functionCallExpr);
        if (argsStart < 0 || argsStart + 1 >= functionCallExpr.length()) {
            return arguments;
        }

        boolean inSingleQuote = false;
        boolean inDoubleQuote = false;
        int parenDepth = 0;
        int braceDepth = 0;
        int bracketDepth = 0;
        int argumentStart = argsStart + 1;

        for (int i = argsStart + 1; i < functionCallExpr.length(); i++) {
            char currentChar = functionCallExpr.charAt(i);
            if (currentChar == '\'' && !inDoubleQuote && !isEscaped(functionCallExpr, i)) {
                inSingleQuote = !inSingleQuote;
                continue;
            }
            if (currentChar == '"' && !inSingleQuote && !isEscaped(functionCallExpr, i)) {
                inDoubleQuote = !inDoubleQuote;
                continue;
            }
            if (inSingleQuote || inDoubleQuote) {
                continue;
            }

            if (currentChar == '(') {
                parenDepth++;
                continue;
            }
            if (currentChar == ')') {
                if (parenDepth == 0) {
                    arguments.add(functionCallExpr.substring(argumentStart, i));
                    return arguments;
                }
                parenDepth--;
                continue;
            }
            if (currentChar == '{') {
                braceDepth++;
                continue;
            }
            if (currentChar == '}') {
                if (braceDepth > 0) {
                    braceDepth--;
                }
                continue;
            }
            if (currentChar == '[') {
                bracketDepth++;
                continue;
            }
            if (currentChar == ']') {
                if (bracketDepth > 0) {
                    bracketDepth--;
                }
                continue;
            }
            if (currentChar == ',' && parenDepth == 0 && braceDepth == 0 && bracketDepth == 0) {
                arguments.add(functionCallExpr.substring(argumentStart, i));
                argumentStart = i + 1;
            }
        }

        return arguments;
    }

    private static int findArgumentsStart(String functionCallExpr) {
        boolean inSingleQuote = false;
        boolean inDoubleQuote = false;
        for (int i = 0; i < functionCallExpr.length(); i++) {
            char currentChar = functionCallExpr.charAt(i);
            if (currentChar == '\'' && !inDoubleQuote && !isEscaped(functionCallExpr, i)) {
                inSingleQuote = !inSingleQuote;
                continue;
            }
            if (currentChar == '"' && !inSingleQuote && !isEscaped(functionCallExpr, i)) {
                inDoubleQuote = !inDoubleQuote;
                continue;
            }
            if (!inSingleQuote && !inDoubleQuote && currentChar == '(') {
                return i;
            }
        }
        return -1;
    }

    private static boolean containsLambdaArrow(String expression) {
        boolean inSingleQuote = false;
        boolean inDoubleQuote = false;
        for (int i = 0; i < expression.length(); i++) {
            char currentChar = expression.charAt(i);
            if (currentChar == '\'' && !inDoubleQuote && !isEscaped(expression, i)) {
                inSingleQuote = !inSingleQuote;
                continue;
            }
            if (currentChar == '"' && !inSingleQuote && !isEscaped(expression, i)) {
                inDoubleQuote = !inDoubleQuote;
                continue;
            }
            if (!inSingleQuote && !inDoubleQuote &&
                currentChar == '-' && i + 1 < expression.length() && expression.charAt(i + 1) == '>') {
                return true;
            }
        }
        return false;
    }

    private static boolean isLambdaLikeParam(List<Token> paramTokens, NfContext nfContext) {
        if (paramTokens == null || paramTokens.isEmpty()) {
            return false;
        }

        for (Token token : paramTokens) {
            if (token.type == TokenType.ARROW) {
                return true;
            }
        }

        if (paramTokens.size() == 1 && paramTokens.get(0).type == TokenType.IDENTIFIER) {
            String identifier = paramTokens.get(0).value;
            return isVisibleCallable(nfContext, identifier);
        }

        return false;
    }

    /**
     * 判断名称在当前词法作用域中是否是函数引用或函数名。
     * 有同名函数引用变量时由变量遮蔽；普通标量变量不阻断函数名解析。
     */
    private static boolean isVisibleCallable(NfContext nfContext, String name) {
        if (nfContext.getVisibleFunRef(name) != null) {
            return true;
        }
        return !nfContext.hasVisibleFunctionReference(name) && nfContext.hasFunction(name);
    }

    public static Class<?> resolveClass(String className) {
        try {
            return globalClassCache.computeIfAbsent(className, key -> {
                try {
                    return Class.forName(key);
                } catch (ClassNotFoundException e) {
                    throw new IllegalStateException(e);
                }
            });
        } catch (IllegalStateException e) {
            Throwable cause = e.getCause();
            if (cause instanceof ClassNotFoundException) {
                throw new NfException(cause, "找不到类: " + className);
            }
            throw e;
        }
    }

    private static PreparedFunctionCall prepareFunctionCall(String expression, FunctionCallInfo callInfo) {
        String functionCallExpr = expression.substring(callInfo.getStartPos(), callInfo.getEndPos());
        try {
            return new PreparedFunctionCall(callInfo, functionCallExpr,
                tokenizeFunctionCallExpression(functionCallExpr));
        } catch (Exception e) {
            return null;
        }
    }

    private static List<Token> tokenizeFunctionCallExpression(String functionCallExpr) {
        return functionCallTokenCache.get(functionCallExpr, key ->
            Collections.unmodifiableList(new java.util.ArrayList<>(NfToken.tokens(key)))
        );
    }

    /**
     * 执行函数调用
     * 
     * @param preparedCall 已准备好的函数调用
     * @param nfContext NF上下文
     * @return 函数返回值
     */
    private static Object executeFunctionCall(PreparedFunctionCall preparedCall, NfContext nfContext) {
        // 创建函数调用语法节点
        FunCallSyntaxNode funCallNode = new FunCallSyntaxNode();
        funCallNode.setValue(preparedCall.tokens);
        if (!preparedCall.tokens.isEmpty()) {
            funCallNode.setLine(preparedCall.tokens.get(0).getLine());
        }
        
        // 保存当前作用域ID
        String savedScopeIdForPreprocess = nfContext.getCurrentScopeId();
        
        try {
            // 执行函数调用
            return funCallNode.executeFunction(nfContext, funCallNode);
        } catch (NfTimeoutException e) {
            throw e;
        } catch (Exception e) {
            String errorMsg = preparedCall.callInfo.isScriptCall() ? "表达式中的导入脚本函数调用执行失败: " : "表达式中的函数调用执行失败: ";
            throw new NfException(e, errorMsg + preparedCall.functionCallExpr);
        } finally {
            if (savedScopeIdForPreprocess != null) {
                nfContext.switchScope(savedScopeIdForPreprocess);
            }
        }
    }

    /**
     * 单次表达式计算使用的临时变量作用域。
     *
     * <p>序号每次调用从 1 开始，因此相同表达式会得到相同的临时变量名，可复用
     * {@link #globalExpressionCache} 中已编译的表达式；临时值只保存在本次调用内，
     * 不写入共享的 {@link NfContext}，避免递归和并发执行互相覆盖。</p>
     */
    private static final class TempVarScope {
        private final Map<String, Object> values = new HashMap<>();
        private long counter = 0L;

        private String next(String prefix) {
            return prefix + (++counter);
        }

        private void put(String name, Object value) {
            values.put(name, value);
        }
    }

    /**
     * 检查字符串是否是有效的标识符
     * 用于判断表达式是否只是单个变量名
     *
     * @param str 待检查的字符串
     * @return 如果是有效标识符返回 true
     */
    private static boolean isValidIdentifier(String str) {
        if (str == null || str.isEmpty()) {
            return false;
        }
        // 标识符必须以字母、下划线或美元符号开头
        if (!Character.isJavaIdentifierStart(str.charAt(0))) {
            return false;
        }
        // 其余字符必须是字母、数字、下划线或美元符号
        for (int i = 1; i < str.length(); i++) {
            if (!Character.isJavaIdentifierPart(str.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    public static void main(String[] args) {
        Object arithmetic = NfCalculator.arithmetic("2 * (3 + 4)", new HashMap<>());
        System.out.println(arithmetic);

        int a = 1;
        int b = 2;
        Map<String, Object> map = new HashMap<String, Object>();
        map.put("a", a);
        map.put("b", b);
        Object arithmetic1 = NfCalculator.arithmetic("a + b", map);
        System.out.println(arithmetic1);

        Object arithmetic2 = NfCalculator.arithmetic("'1'+ '2'", map);
        System.out.println(arithmetic2);


        map.put("UUID", java.util.UUID.class);
        Object arithmetic3 = NfCalculator.arithmetic("UUID.randomUUID().toString()", map);
        System.out.println(arithmetic3);
    }


}
