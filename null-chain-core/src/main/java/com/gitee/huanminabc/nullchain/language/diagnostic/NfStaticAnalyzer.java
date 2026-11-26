package com.gitee.huanminabc.nullchain.language.diagnostic;

import com.gitee.huanminabc.nullchain.language.syntaxNode.SyntaxNode;
import com.gitee.huanminabc.nullchain.language.syntaxNode.SyntaxNodeAbs;
import com.gitee.huanminabc.nullchain.language.syntaxNode.SyntaxNodeType;
import com.gitee.huanminabc.nullchain.language.syntaxNode.linenode.ImportSyntaxNode;
import com.gitee.huanminabc.nullchain.language.syntaxNode.blocknode.IFSyntaxNode;
import com.gitee.huanminabc.nullchain.language.syntaxNode.linenode.LambdaSyntaxNode;
import com.gitee.huanminabc.nullchain.language.token.Token;
import com.gitee.huanminabc.nullchain.language.token.TokenType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * NF 最小静态分析器。
 *
 * <p>只做确定性强、可豁免的检查，所有新增检查均为 warning，不改变执行结果。
 * 分析器不读取运行时 {@code NfContext}，也不改变解析结果和查找顺序。</p>
 */
public final class NfStaticAnalyzer {

    /**
     * NfContext 内置的小写类型别名。它们不是脚本变量，声明位置不应产生
     * “未定义变量” warning；其余内置别名以大写开头，已由大小写规则跳过。
     */
    private static final Set<String> BUILT_IN_TYPE_NAMES = createBuiltInTypeNames();

    private final String source;
    private final Set<String> knownVariables;
    private final Set<String> functions = new HashSet<>();
    private final Map<String, FunctionSignature> functionSignatures = new HashMap<>();
    private final Set<String> imports = new HashSet<>();
    private final Set<String> globalVariables = new HashSet<>();
    private final List<NfDiagnostic> diagnostics = new ArrayList<>();
    private final Set<String> diagnosticKeys = new LinkedHashSet<>();

    private NfStaticAnalyzer(String source, Set<String> knownVariables) {
        this.source = source;
        this.knownVariables = knownVariables == null
            ? Collections.<String>emptySet() : knownVariables;
    }

    private static Set<String> createBuiltInTypeNames() {
        Set<String> names = new HashSet<>();
        Collections.addAll(names, "int", "long", "short", "byte", "char",
            "float", "double", "boolean", "bool");
        return Collections.unmodifiableSet(names);
    }

    /**
     * 分析已解析的语法树。
     *
     * @param roots 根节点列表
     * @param source 原始脚本，可为 null（此时不生成源码片段）
     * @param knownVariables 调用方已知的宿主变量/可调用名
     * @return 不可变诊断列表，按发现顺序排列
     */
    public static List<NfDiagnostic> analyze(List<SyntaxNode> roots, String source,
                                             Set<String> knownVariables) {
        if (roots == null || roots.isEmpty()) {
            return Collections.emptyList();
        }
        NfStaticAnalyzer analyzer = new NfStaticAnalyzer(source, knownVariables);
        try {
            analyzer.prepare(roots);
            analyzer.analyzeRoot(roots);
            for (SyntaxNode root : roots) {
                if (root != null && root.getType() == SyntaxNodeType.FUN_DEF_EXP) {
                    analyzer.analyzeFunction(root);
                }
            }
        } catch (RuntimeException e) {
            analyzer.add(NfDiagnostic.warning(NfDiagnosticCodes.STATIC_ANALYSIS_FAILED,
                "静态分析未完成: " + e.getMessage(), null, null, null,
                "请检查脚本结构；该警告不影响执行", null));
        }
        return Collections.unmodifiableList(new ArrayList<>(analyzer.diagnostics));
    }

    private void prepare(List<SyntaxNode> roots) {
        for (SyntaxNode root : roots) {
            if (root instanceof ImportSyntaxNode) {
                ImportSyntaxNode importNode = (ImportSyntaxNode) root;
                if (importNode.getName() != null) {
                    imports.add(importNode.getName());
                }
            }
        }
        for (SyntaxNode root : roots) {
            FunctionSignature signature = parseFunctionSignature(root);
            if (signature != null) {
                functions.add(signature.name);
                functionSignatures.put(signature.name, signature);
            }
        }
        collectDeclaredNames(roots, globalVariables, true);
        globalVariables.add("log");
        globalVariables.add("$params");
        globalVariables.add("$preValue");
        globalVariables.add("$threadFactoryName");
        globalVariables.add("null");
        globalVariables.add("this");
    }

    private void analyzeRoot(List<SyntaxNode> roots) {
        Set<String> known = new HashSet<>();
        known.addAll(globalVariables);
        known.addAll(functions);
        known.addAll(imports);
        known.addAll(knownVariables);
        known.addAll(BUILT_IN_TYPE_NAMES);

        List<Token> tokens = new ArrayList<>();
        for (SyntaxNode root : roots) {
            if (root == null || root.getType() == SyntaxNodeType.FUN_DEF_EXP) {
                continue;
            }
            collectAnalysisTokens(root, tokens);
            checkUnreachable(root);
        }
        checkTokens(tokens, known, globalVariables);
    }

    private void analyzeFunction(SyntaxNode functionNode) {
        FunctionSignature signature = parseFunctionSignature(functionNode);
        if (signature == null) {
            return;
        }
        Set<String> localVariables = new HashSet<>();
        collectDeclaredNames(functionNode, localVariables, false);
        localVariables.addAll(signature.parameters);

        Set<String> known = new HashSet<>();
        known.addAll(globalVariables);
        known.addAll(functions);
        known.addAll(imports);
        known.addAll(knownVariables);
        known.addAll(BUILT_IN_TYPE_NAMES);
        known.addAll(localVariables);

        List<Token> tokens = new ArrayList<>();
        for (SyntaxNode node : childNodes(functionNode)) {
            collectAnalysisTokens(node, tokens);
        }
        checkUnreachable(functionNode);
        checkTokens(tokens, known, localVariables);
        checkUnusedLocals(functionNode, signature);
    }

    private void checkTokens(List<Token> tokens, Set<String> known, Set<String> shadowableNames) {
        for (int i = 0; i < tokens.size(); i++) {
            Token token = tokens.get(i);
            if (token == null || token.type != TokenType.IDENTIFIER) {
                continue;
            }
            String name = token.value;
            if (name == null || name.isEmpty() || name.startsWith("$")) {
                continue;
            }
            Token previous = previousMeaningful(tokens, i);
            Token next = nextMeaningful(tokens, i);
            boolean afterDot = previous != null && previous.type == TokenType.DOT;
            boolean afterNew = previous != null
                && (previous.type == TokenType.NEW || previous.type == TokenType.INSTANCEOF);
            if (afterDot || afterNew) {
                continue;
            }

            if (next != null && next.type == TokenType.LPAREN) {
                checkFunctionCall(token, name, tokens, i, known, shadowableNames);
                continue;
            }

            if (known.contains(name) || Character.isUpperCase(name.charAt(0))) {
                continue;
            }
            if ("global".equals(name) && next != null && next.type == TokenType.DOT) {
                continue;
            }
            add(NfDiagnostic.warning(NfDiagnosticCodes.UNDEFINED_VARIABLE,
                "变量 '" + name + "' 未在脚本作用域、导入或已知宿主变量中声明",
                token.line, token.column, snippet(token.line),
                "请先声明变量，或通过 NfProgram.compile(source, knownVariables) 告知宿主变量", name));
        }
    }

    private void checkFunctionCall(Token token, String name, List<Token> tokens, int nameIndex,
                                   Set<String> known, Set<String> shadowableNames) {
        FunctionSignature signature = functionSignatures.get(name);
        if (signature == null) {
            if (!known.contains(name) && !Character.isUpperCase(name.charAt(0))) {
                add(NfDiagnostic.warning(NfDiagnosticCodes.UNDEFINED_FUNCTION,
                    "函数 '" + name + "' 未在脚本中定义，也不是已知可调用名",
                    token.line, token.column, snippet(token.line),
                    "请先定义函数，或把宿主函数名加入 knownVariables", name));
            }
            return;
        }
        if (shadowableNames.contains(name)) {
            // 同名 Fun 引用变量可能遮蔽函数名，交给运行时解析
            return;
        }
        Token lparen = nextMeaningful(tokens, nameIndex);
        if (lparen == null || lparen.type != TokenType.LPAREN) {
            return;
        }
        int actualCount = countArguments(tokens, nameIndex + 1);
        boolean matched = signature.varArgs
            ? actualCount >= signature.parameters.size() - 1
            : actualCount == signature.parameters.size();
        if (!matched) {
            String expected = signature.varArgs
                ? "至少 " + (signature.parameters.size() - 1) + " 个"
                : String.valueOf(signature.parameters.size());
            add(NfDiagnostic.warning(NfDiagnosticCodes.FUNCTION_ARITY_MISMATCH,
                "函数 '" + name + "' 期望 " + expected + " 个参数，实际传入 " + actualCount + " 个",
                token.line, token.column, snippet(token.line),
                "请检查调用参数；该诊断不阻断执行", name));
        }
    }

    private int countArguments(List<Token> tokens, int afterNameIndex) {
        int parenDepth = 0;
        int braceDepth = 0;
        int count = 0;
        boolean hasContent = false;
        for (int i = afterNameIndex; i < tokens.size(); i++) {
            Token token = tokens.get(i);
            if (token.type == TokenType.LPAREN) {
                parenDepth++;
                if (parenDepth == 1) {
                    continue;
                }
            } else if (token.type == TokenType.RPAREN) {
                parenDepth--;
                if (parenDepth == 0) {
                    return hasContent ? count + 1 : 0;
                }
            } else if (token.type == TokenType.LBRACE) {
                braceDepth++;
            } else if (token.type == TokenType.RBRACE) {
                if (braceDepth > 0) {
                    braceDepth--;
                }
            }
            if (parenDepth == 1 && braceDepth == 0) {
                if (token.type == TokenType.COMMA) {
                    count++;
                } else if (token.type != TokenType.LINE_END && token.type != TokenType.COMMENT) {
                    hasContent = true;
                }
            }
        }
        return hasContent ? count + 1 : 0;
    }

    private void checkUnreachable(SyntaxNode node) {
        List<SyntaxNode> children = childNodes(node);
        if (children.isEmpty()) {
            return;
        }
        boolean ifBranchContainer = node instanceof IFSyntaxNode
            && ((IFSyntaxNode) node).getIfType() == null;
        if (!ifBranchContainer) {
            boolean terminated = false;
            for (SyntaxNode child : children) {
                if (child == null) {
                    continue;
                }
                if (terminated) {
                    int line = child.getLine() == null ? 0 : child.getLine();
                    add(NfDiagnostic.warning(NfDiagnosticCodes.UNREACHABLE_CODE,
                        "该语句位于无条件退出语句之后，不会被执行",
                        child.getLine(), firstColumn(child), snippet(line),
                        "请删除不可达语句或调整控制流", null));
                    continue;
                }
                if (isTerminator(child)) {
                    terminated = true;
                }
            }
        }
        for (SyntaxNode child : children) {
            if (child != null) {
                checkUnreachable(child);
            }
        }
    }

    private static boolean isTerminator(SyntaxNode node) {
        SyntaxNodeType type = node.getType();
        return type == SyntaxNodeType.RETURN_EXP
            || type == SyntaxNodeType.BREAK_EXP
            || type == SyntaxNodeType.BREAK_ALL_EXP
            || type == SyntaxNodeType.CONTINUE_EXP;
    }

    private void checkUnusedLocals(SyntaxNode functionNode, FunctionSignature signature) {
        List<LocalDeclaration> declarations = new ArrayList<>();
        for (SyntaxNode child : childNodes(functionNode)) {
            collectLocalDeclarations(child, declarations);
        }
        if (declarations.isEmpty()) {
            return;
        }
        List<Token> referenceTokens = new ArrayList<>();
        for (SyntaxNode child : childNodes(functionNode)) {
            collectReferenceTokens(child, referenceTokens);
        }
        for (LocalDeclaration declaration : declarations) {
            if (signature.parameters.contains(declaration.name)) {
                continue;
            }
            boolean used = false;
            for (Token token : referenceTokens) {
                if (token == declaration.token) {
                    continue;
                }
                if (token.type == TokenType.IDENTIFIER && declaration.name.equals(token.value)) {
                    used = true;
                    break;
                }
                if ((token.type == TokenType.STRING || token.type == TokenType.TEMPLATE_STRING)
                    && containsIdentifier(token.value, declaration.name)) {
                    used = true;
                    break;
                }
            }
            if (!used) {
                add(NfDiagnostic.warning(NfDiagnosticCodes.UNUSED_VARIABLE,
                    "局部变量 '" + declaration.name + "' 已声明但未被读取",
                    declaration.token.line, declaration.token.column, snippet(declaration.token.line),
                    "请删除未使用变量，或忽略此 warning", declaration.name));
            }
        }
    }

    private void collectLocalDeclarations(SyntaxNode node, List<LocalDeclaration> declarations) {
        if (node == null || node.getType() == SyntaxNodeType.FUN_DEF_EXP) {
            return;
        }
        if (node instanceof LambdaSyntaxNode) {
            // LambdaSyntaxNode 把变量名单独保存，没有放进 value；补一个带行号的
            // 声明 token，使函数内未使用的 Lambda 变量也能被 NF1104 检出。
            LambdaSyntaxNode lambda = (LambdaSyntaxNode) node;
            if (lambda.getVarName() != null) {
                declarations.add(new LocalDeclaration(lambda.getVarName(),
                    new Token(TokenType.IDENTIFIER, lambda.getVarName(), lambda.getLine())));
            }
        }
        List<Token> value = node.getValue();
        if (value != null && !value.isEmpty()) {
            for (Token nameToken : declarationNameTokens(node, value)) {
                declarations.add(new LocalDeclaration(nameToken.value, nameToken));
            }
        }
        for (SyntaxNode child : childNodes(node)) {
            collectLocalDeclarations(child, declarations);
        }
    }

    private static Integer firstColumn(SyntaxNode node) {
        List<Token> value = node.getValue();
        if (value != null) {
            for (Token token : value) {
                if (token != null && token.column != null) {
                    return token.column;
                }
            }
        }
        return null;
    }

    private void collectDeclaredNames(List<SyntaxNode> nodes, Set<String> names, boolean skipFunctionBodies) {
        for (SyntaxNode node : nodes) {
            if (node == null) {
                continue;
            }
            if (node.getType() == SyntaxNodeType.FUN_DEF_EXP && skipFunctionBodies) {
                continue;
            }
            collectDeclaredNames(node, names, skipFunctionBodies);
        }
    }

    private void collectDeclaredNames(SyntaxNode node, Set<String> names, boolean skipFunctionBodies) {
        if (node == null || (node.getType() == SyntaxNodeType.FUN_DEF_EXP && skipFunctionBodies)) {
            return;
        }
        List<Token> value = node.getValue();
        if (value != null && !value.isEmpty()) {
            for (Token declaration : declarationNameTokens(node, value)) {
                if (declaration.value != null) {
                    names.add(declaration.value);
                }
            }
            if (node.getType() == SyntaxNodeType.FOR_EXP) {
                addLoopVariables(value, names);
            }
        }
        if (node instanceof LambdaSyntaxNode) {
            LambdaSyntaxNode lambda = (LambdaSyntaxNode) node;
            if (lambda.getVarName() != null) {
                names.add(lambda.getVarName());
            }
        }
        for (SyntaxNode child : childNodes(node)) {
            collectDeclaredNames(child, names, skipFunctionBodies);
        }
    }

    private static void addLoopVariables(List<Token> value, Set<String> names) {
        int inIndex = -1;
        for (int i = 0; i < value.size(); i++) {
            if (value.get(i).type == TokenType.IN) {
                inIndex = i;
                break;
            }
        }
        if (inIndex <= 0) {
            return;
        }
        // ForSyntaxNode 已经把开头的 for 关键字移除，value[0] 就是循环变量。
        for (int i = 0; i < inIndex; i++) {
            Token token = value.get(i);
            if (token.type == TokenType.IDENTIFIER) {
                names.add(token.value);
            }
        }
    }

    private static List<Token> declarationNameTokens(SyntaxNode node, List<Token> value) {
        SyntaxNodeType type = node.getType();
        if (type == SyntaxNodeType.DECLARE_EXP) {
            return value.size() >= 2 && value.get(1).type == TokenType.IDENTIFIER
                ? Collections.singletonList(value.get(1)) : Collections.<Token>emptyList();
        }
        if (type == SyntaxNodeType.VAR_EXP) {
            List<Token> names = new ArrayList<>();
            for (int i = 1; i < value.size(); i++) {
                Token token = value.get(i);
                if (token.type == TokenType.ASSIGN) {
                    break;
                }
                if (token.type == TokenType.IDENTIFIER) {
                    names.add(token);
                    continue;
                }
                if (token.type == TokenType.COLON) {
                    // 跳过类型名，继续找下一个变量
                    i++;
                }
            }
            return names;
        }
        if (type == SyntaxNodeType.ASSIGN_EXP) {
            int assignIndex = -1;
            for (int i = 0; i < value.size(); i++) {
                if (value.get(i).type == TokenType.ASSIGN) {
                    assignIndex = i;
                    break;
                }
            }
            if (assignIndex == 2 && value.get(0).type == TokenType.IDENTIFIER
                && value.get(1).type == TokenType.IDENTIFIER) {
                return Collections.singletonList(value.get(1));
            }
            if (assignIndex == 2 && value.get(0).type == TokenType.FUN_TYPE
                && value.get(1).type == TokenType.IDENTIFIER) {
                return Collections.singletonList(value.get(1));
            }
            if (assignIndex > 2 && value.get(assignIndex - 1).type == TokenType.IDENTIFIER) {
                for (int i = 0; i < assignIndex; i++) {
                    if (value.get(i).type == TokenType.FUN_TYPE) {
                        return Collections.singletonList(value.get(assignIndex - 1));
                    }
                }
            }
        }
        return Collections.emptyList();
    }

    private static List<Token> collectReferenceTokens(SyntaxNode node, List<Token> tokens) {
        if (node == null) {
            return tokens;
        }
        List<Token> value = node.getValue();
        if (value != null) {
            tokens.addAll(value);
        }
        if (node instanceof LambdaSyntaxNode) {
            List<Token> body = ((LambdaSyntaxNode) node).getLambdaBodyTokens();
            if (body != null) {
                tokens.addAll(body);
            }
        }
        for (SyntaxNode child : childNodes(node)) {
            collectReferenceTokens(child, tokens);
        }
        return tokens;
    }

    private static List<Token> collectAnalysisTokens(SyntaxNode node, List<Token> tokens) {
        if (node == null) {
            return tokens;
        }
        if (node.getType() == SyntaxNodeType.FUN_DEF_EXP
            || node.getType() == SyntaxNodeType.IMPORT_EXP) {
            return tokens;
        }
        if (node instanceof LambdaSyntaxNode) {
            // Lambda 体在解析期没有独立 AST；保守跳过，避免把闭包变量误报为未定义
            return tokens;
        }
        List<Token> value = node.getValue();
        if (value != null) {
            addNonLambdaTokens(value, tokens);
        }
        for (SyntaxNode child : childNodes(node)) {
            collectAnalysisTokens(child, tokens);
        }
        return tokens;
    }

    /**
     * 跳过表达式中的内联 Lambda 区域。内联 Lambda 在解析期不是独立 AST，
     * 形参和函数体仍留在父节点 value 中；这里按 {@code (params) -> { body }}
     * 的 token 边界保守跳过，避免把形参误报为未定义变量。
     */
    private static void addNonLambdaTokens(List<Token> source, List<Token> target) {
        int index = 0;
        while (index < source.size()) {
            int end = inlineLambdaEnd(source, index);
            if (end > index) {
                index = end + 1;
                continue;
            }
            target.add(source.get(index));
            index++;
        }
    }

    private static int inlineLambdaEnd(List<Token> tokens, int start) {
        int arrowIndex;
        if (tokens.get(start).type == TokenType.LPAREN) {
            int close = matchingToken(tokens, start, TokenType.LPAREN, TokenType.RPAREN);
            if (close < 0) {
                return -1;
            }
            arrowIndex = nextMeaningfulIndex(tokens, close + 1);
        } else if (tokens.get(start).type == TokenType.IDENTIFIER) {
            arrowIndex = nextMeaningfulIndex(tokens, start + 1);
        } else {
            return -1;
        }
        if (arrowIndex < 0 || tokens.get(arrowIndex).type != TokenType.ARROW) {
            return -1;
        }
        int bodyStart = nextMeaningfulIndex(tokens, arrowIndex + 1);
        if (bodyStart < 0 || tokens.get(bodyStart).type != TokenType.LBRACE) {
            return -1;
        }
        return matchingToken(tokens, bodyStart, TokenType.LBRACE, TokenType.RBRACE);
    }

    private static int matchingToken(List<Token> tokens, int openIndex,
                                     TokenType openType, TokenType closeType) {
        int depth = 0;
        for (int i = openIndex; i < tokens.size(); i++) {
            Token token = tokens.get(i);
            if (token.type == openType) {
                depth++;
            } else if (token.type == closeType) {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        return -1;
    }

    private static int nextMeaningfulIndex(List<Token> tokens, int from) {
        for (int i = from; i < tokens.size(); i++) {
            Token token = tokens.get(i);
            if (token.type != TokenType.LINE_END && token.type != TokenType.COMMENT) {
                return i;
            }
        }
        return -1;
    }

    private static List<SyntaxNode> childNodes(SyntaxNode node) {
        if (!(node instanceof SyntaxNodeAbs)) {
            return Collections.emptyList();
        }
        List<SyntaxNode> children = ((SyntaxNodeAbs) node).getChildSyntaxNodeList();
        return children == null ? Collections.<SyntaxNode>emptyList() : children;
    }

    private static Token previousMeaningful(List<Token> tokens, int index) {
        for (int i = index - 1; i >= 0; i--) {
            Token token = tokens.get(i);
            if (token.type != TokenType.LINE_END && token.type != TokenType.COMMENT) {
                return token;
            }
        }
        return null;
    }

    private static Token nextMeaningful(List<Token> tokens, int index) {
        for (int i = index + 1; i < tokens.size(); i++) {
            Token token = tokens.get(i);
            if (token.type != TokenType.LINE_END && token.type != TokenType.COMMENT) {
                return token;
            }
        }
        return null;
    }

    private static boolean containsIdentifier(String text, String name) {
        if (text == null || name == null || text.isEmpty() || name.isEmpty()) {
            return false;
        }
        int from = 0;
        while (true) {
            int index = text.indexOf(name, from);
            if (index < 0) {
                return false;
            }
            boolean leftBoundary = index == 0 || !Character.isJavaIdentifierPart(text.charAt(index - 1));
            int end = index + name.length();
            boolean rightBoundary = end >= text.length() || !Character.isJavaIdentifierPart(text.charAt(end));
            if (leftBoundary && rightBoundary) {
                return true;
            }
            from = index + 1;
        }
    }

    private String snippet(Integer line) {
        if (source == null || line == null || line <= 0) {
            return null;
        }
        int current = 1;
        int start = 0;
        for (int i = 0; i <= source.length(); i++) {
            if (i == source.length() || source.charAt(i) == '\n') {
                if (current == line) {
                    return source.substring(start, i).trim();
                }
                current++;
                start = i + 1;
            }
        }
        return null;
    }

    private void add(NfDiagnostic diagnostic) {
        String key = diagnostic.getSeverity() + "|" + diagnostic.getCode() + "|"
            + diagnostic.getLine() + "|" + diagnostic.getColumn() + "|" + diagnostic.getMessage();
        if (diagnosticKeys.add(key)) {
            diagnostics.add(diagnostic);
        }
    }

    private FunctionSignature parseFunctionSignature(SyntaxNode node) {
        if (node == null || node.getType() != SyntaxNodeType.FUN_DEF_EXP) {
            return null;
        }
        List<Token> value = node.getValue();
        if (value == null || value.isEmpty()) {
            return null;
        }
        int index = 0;
        if (value.get(index).type == TokenType.FUN) {
            index++;
        }
        if (index >= value.size() || value.get(index).type != TokenType.IDENTIFIER) {
            return null;
        }
        String name = value.get(index).value;
        index++;
        while (index < value.size() && value.get(index).type != TokenType.LPAREN) {
            index++;
        }
        if (index >= value.size()) {
            return null;
        }
        List<String> parameters = new ArrayList<>();
        boolean varArgs = false;
        int depth = 0;
        int angleDepth = 0;
        List<Token> current = new ArrayList<>();
        for (; index < value.size(); index++) {
            Token token = value.get(index);
            if (token.type == TokenType.LPAREN) {
                depth++;
                if (depth == 1) {
                    continue;
                }
            } else if (token.type == TokenType.RPAREN) {
                depth--;
                if (depth == 0) {
                    addParameter(current, parameters);
                    break;
                }
            }
            if (depth == 1) {
                if (token.type == TokenType.LT) {
                    angleDepth++;
                } else if (token.type == TokenType.GT && angleDepth > 0) {
                    angleDepth--;
                }
                if (token.type == TokenType.COMMA && angleDepth == 0) {
                    addParameter(current, parameters);
                    current.clear();
                } else if (token.type != TokenType.LINE_END && token.type != TokenType.COMMENT) {
                    current.add(token);
                }
            }
        }
        for (int i = 1; i < value.size() && i < index; i++) {
            if (value.get(i).type == TokenType.DOT2
                && i + 1 < value.size() && value.get(i + 1).type == TokenType.DOT) {
                varArgs = true;
                break;
            }
        }
        return new FunctionSignature(name, parameters, varArgs);
    }

    private static void addParameter(List<Token> tokens, List<String> parameters) {
        Token nameToken = null;
        for (Token token : tokens) {
            if (token.type == TokenType.IDENTIFIER) {
                nameToken = token;
            }
        }
        if (nameToken != null && nameToken.value != null) {
            parameters.add(nameToken.value);
        }
    }

    private static class FunctionSignature {
        private final String name;
        private final List<String> parameters;
        private final boolean varArgs;

        private FunctionSignature(String name, List<String> parameters, boolean varArgs) {
            this.name = name;
            this.parameters = parameters;
            this.varArgs = varArgs;
        }
    }

    private static class LocalDeclaration {
        private final String name;
        private final Token token;

        private LocalDeclaration(String name, Token token) {
            this.name = name;
            this.token = token;
        }
    }
}
