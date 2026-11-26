package com.gitee.huanminabc.nullchain.language.syntaxNode.linenode;

import com.gitee.huanminabc.nullchain.language.NfCalculator;
import com.gitee.huanminabc.nullchain.language.NfException;
import com.gitee.huanminabc.nullchain.language.NfReturnException;
import com.gitee.huanminabc.nullchain.language.NfSynta;
import com.gitee.huanminabc.nullchain.language.NfSyntaxException;
import com.gitee.huanminabc.nullchain.language.internal.FunDefInfo;
import com.gitee.huanminabc.nullchain.language.internal.FunRefInfo;
import com.gitee.huanminabc.nullchain.language.internal.FunTypeInfo;
import com.gitee.huanminabc.nullchain.language.internal.NfContext;
import com.gitee.huanminabc.nullchain.language.internal.NfContextScope;
import com.gitee.huanminabc.nullchain.language.internal.NfContextScopeType;
import com.gitee.huanminabc.nullchain.language.internal.ParseScopeTracker;
import com.gitee.huanminabc.nullchain.language.syntaxNode.LineSyntaxNode;
import com.gitee.huanminabc.nullchain.language.syntaxNode.SyntaxNode;
import com.gitee.huanminabc.nullchain.language.syntaxNode.SyntaxNodeType;
import com.gitee.huanminabc.nullchain.language.token.Token;
import com.gitee.huanminabc.nullchain.language.token.TokenType;
import com.gitee.huanminabc.nullchain.language.utils.SyntaxNodeUtil;
import com.gitee.huanminabc.nullchain.language.utils.TokenUtil;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.ArrayList;
import java.util.List;

/**
 * return语句语法节点
 * 
 * <p>支持return语句语法：return 表达式1,表达式2,...（支持多返回值）</p>
 * <p>示例：return a + b</p>
 * <p>示例：return name, age</p>
 *
 * @author huanmin
 * @date 2024/11/22
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class ReturnSyntaxNode extends LineSyntaxNode {

    public ReturnSyntaxNode() {
        super(SyntaxNodeType.RETURN_EXP);
    }

    public ReturnSyntaxNode(SyntaxNodeType type) {
        super(type);
    }

    @Override
    protected TokenType getTargetTokenType() {
        return TokenType.RETURN;
    }

    @Override
    public boolean buildStatement(List<Token> tokens, List<SyntaxNode> syntaxNodeList) {
        int tokensSize = tokens.size();
        if (tokensSize < 1) {
            return false;
        }

        // 检查第一个token是否是RETURN
        if (tokens.get(0).type != TokenType.RETURN) {
            return false;
        }

        // 确定结束位置
        int startIndex = 0;
        // 使用支持花括号嵌套的方法，以正确处理包含 Lambda 表达式的 return 语句
        int endIndex = SyntaxNodeUtil.findLineEndIndexWithBraceTracking(tokens, startIndex);

        // 截取return语句的标记序列,不包含LINE_END
        List<Token> newToken = new ArrayList<>(tokens.subList(startIndex, endIndex));
        // 删除已经解析的标记
        tokens.subList(startIndex, endIndex).clear();

        // 去掉注释
        SyntaxNodeUtil.removeComments(newToken);

        // 顶层 return 在解析期拒绝，包括未执行分支中的 return；Lambda 体按函数边界处理
        ParseScopeTracker tracker = NfSynta.getCurrentTracker();
        if (tracker != null && !tracker.isInFunction()) {
            throw new NfSyntaxException(
                newToken.get(0).getLine(),
                "return语句位置错误",
                "return 只能出现在函数或 Lambda 内部",
                TokenUtil.mergeToken(newToken).toString(),
                "请将顶层 return 改为 export，或把需要返回的逻辑移入函数/Lambda"
            );
        }

        ReturnSyntaxNode returnSyntaxNode = new ReturnSyntaxNode(SyntaxNodeType.RETURN_EXP);
        returnSyntaxNode.setValue(newToken);
        // 设置行号
        returnSyntaxNode.setLine(newToken.get(0).getLine());
        syntaxNodeList.add(returnSyntaxNode);

        return true;
    }

    @Override
    public void run(NfContext context, SyntaxNode syntaxNode) {
        List<Token> valueTokens = syntaxNode.getValue();
        if (valueTokens == null || valueTokens.isEmpty()) {
            throw new NfException("Line:{} ,return语句tokens不能为空 , syntax: {}",
                syntaxNode.getLine(), syntaxNode);
        }

        // 去掉RETURN关键字
        if (valueTokens.get(0).type != TokenType.RETURN) {
            throw new NfException("Line:{} ,return语句语法错误，缺少return关键字 , syntax: {}",
                syntaxNode.getLine(), syntaxNode);
        }
        List<Token> expTokens = valueTokens.subList(1, valueTokens.size());

        if (expTokens.isEmpty()) {
            // 没有返回值：记录 null 并立即退出当前函数或 Lambda
            NfContextScope functionScope = context.findByTypeScope(NfContextScopeType.ALL);
            if (functionScope == null) {
                functionScope = context.getCurrentScope();
            }
            functionScope.addVariable(new com.gitee.huanminabc.nullchain.language.internal.NfVariableInfo(
                "$__return__", null, Object.class));
            throw new NfReturnException(syntaxNode.getLine());
        }

        // 解析返回值（支持多返回值，用逗号分割）
        List<Object> returnValues = new ArrayList<>();
        List<Token> currentExp = new ArrayList<>();
        int parenDepth = 0;      // 括号深度
        int braceDepth = 0;      // 大括号深度

        for (Token token : expTokens) {
            // 更新深度计数器
            if (token.type == TokenType.LPAREN) {
                parenDepth++;
            } else if (token.type == TokenType.RPAREN) {
                parenDepth--;
            } else if (token.type == TokenType.LBRACE) {
                braceDepth++;
            } else if (token.type == TokenType.RBRACE) {
                braceDepth--;
            }

            // 只有在顶层（深度为0）的逗号才是返回值分隔符
            if (token.type == TokenType.COMMA && parenDepth == 0 && braceDepth == 0) {
                if (!currentExp.isEmpty()) {
                    // 计算当前表达式
                    Object value = evaluateReturnValue(currentExp, context, syntaxNode.getLine());
                    returnValues.add(value);
                    currentExp.clear();
                }
            } else {
                currentExp.add(token);
            }
        }

        // 处理最后一个表达式
        if (!currentExp.isEmpty()) {
            Object value = evaluateReturnValue(currentExp, context, syntaxNode.getLine());
            returnValues.add(value);
        }

        // 将返回值存储到函数作用域的特定变量中
        // 必须存储到函数作用域（ALL类型）而不是当前作用域（可能是IF作用域）
        NfContextScope functionScope = context.findByTypeScope(NfContextScopeType.ALL);
        if (functionScope == null) {
            functionScope = context.getCurrentScope();
        }
        if (returnValues.size() == 1) {
            // 单返回值：null 使用 Object.class 作为类型元数据，避免裸 NPE
            Object returnValue = returnValues.get(0);
            Class<?> returnType = returnValue != null ? returnValue.getClass() : Object.class;
            functionScope.addVariable(new com.gitee.huanminabc.nullchain.language.internal.NfVariableInfo(
                "$__return__", returnValue, returnType));
        } else {
            // 多返回值，使用List存储
            functionScope.addVariable(new com.gitee.huanminabc.nullchain.language.internal.NfVariableInfo(
                "$__return__", returnValues, java.util.List.class));
        }

        // 抛出返回异常，提前终止函数体的执行
        throw new NfReturnException(syntaxNode.getLine());
    }

    /**
     * 计算返回值表达式
     * 支持普通表达式和 Lambda 表达式
     *
     * @param expTokens 表达式 token 列表
     * @param context 上下文
     * @param line 行号
     * @return 计算结果
     */
    private Object evaluateReturnValue(List<Token> expTokens, NfContext context, int line) {
        // 只有整个 return 表达式恰好是 Lambda 时才按 Lambda 返回处理。
        // 不能因为表达式中任意位置出现 "(...) -> {...}" 就把整段截成 Lambda，
        // 否则 return javaMethod((x) -> {...}, 1) 会静默丢弃外层调用。
        int[] lambdaBounds = findWholeLambdaBounds(expTokens);
        if (lambdaBounds != null) {
            return parseLambdaInReturn(expTokens, lambdaBounds[0], lambdaBounds[1],
                lambdaBounds[2], lambdaBounds[3], context, line);
        }

        // 检查是否是单个标识符（可能是函数名或函数引用变量）
        if (expTokens.size() == 1 && expTokens.get(0).type == TokenType.IDENTIFIER) {
            String funcName = expTokens.get(0).value;
            FunRefInfo visibleFunRef = context.getVisibleFunRef(funcName);
            if (visibleFunRef != null) {
                // 返回可见的函数引用变量
                return visibleFunRef;
            }
            if (!context.hasVisibleFunctionReference(funcName) && context.hasFunction(funcName)) {
                // 返回已定义函数的引用
                return createFunctionRef(funcName, context);
            }
        }

        // 普通表达式，使用 NfCalculator 计算
        StringBuilder exp = TokenUtil.mergeToken(expTokens);
        return NfCalculator.arithmetic(exp.toString(), context);
    }

    /**
     * 判断表达式是否整体是 {@code (params) -> { body }}，允许整体外层再包任意层括号。
     *
     * @return {LPAREN, RPAREN, LBRACE, RBRACE} 下标；不是整体 Lambda 时返回 null
     */
    private static int[] findWholeLambdaBounds(List<Token> tokens) {
        int start = nextMeaningfulIndex(tokens, 0);
        int end = previousMeaningfulIndex(tokens, tokens.size());
        while (start >= 0 && end >= 0 && start < end
            && tokens.get(start).type == TokenType.LPAREN
            && tokens.get(end).type == TokenType.RPAREN) {
            int close = findMatchingToken(tokens, start, TokenType.LPAREN, TokenType.RPAREN);
            if (close != end) {
                break;
            }
            start = nextMeaningfulIndex(tokens, start + 1);
            end = previousMeaningfulIndex(tokens, end);
        }
        if (start < 0 || end < 0 || tokens.get(start).type != TokenType.LPAREN) {
            return null;
        }

        int rparen = findMatchingToken(tokens, start, TokenType.LPAREN, TokenType.RPAREN);
        if (rparen < 0) {
            return null;
        }
        int arrow = nextMeaningfulIndex(tokens, rparen + 1);
        if (arrow < 0 || arrow > end || tokens.get(arrow).type != TokenType.ARROW) {
            return null;
        }
        int lbrace = nextMeaningfulIndex(tokens, arrow + 1);
        if (lbrace < 0 || lbrace > end || tokens.get(lbrace).type != TokenType.LBRACE) {
            return null;
        }
        int rbrace = findMatchingToken(tokens, lbrace, TokenType.LBRACE, TokenType.RBRACE);
        if (rbrace != end) {
            return null;
        }
        return new int[]{start, rparen, lbrace, rbrace};
    }

    private static int findMatchingToken(List<Token> tokens, int openIndex,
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
        for (int i = Math.max(0, from); i < tokens.size(); i++) {
            Token token = tokens.get(i);
            if (token.type != TokenType.LINE_END && token.type != TokenType.COMMENT) {
                return i;
            }
        }
        return -1;
    }

    private static int previousMeaningfulIndex(List<Token> tokens, int from) {
        for (int i = Math.min(from, tokens.size()) - 1; i >= 0; i--) {
            Token token = tokens.get(i);
            if (token.type != TokenType.LINE_END && token.type != TokenType.COMMENT) {
                return i;
            }
        }
        return -1;
    }


    /**
     * 解析 Return 语句中的 Lambda 表达式
     * 例如：return (x) -> { return x * 2 }
     */
    private Object parseLambdaInReturn(List<Token> expTokens, int lparenIndex, int rparenIndex,
                                       int lbraceIndex, int rbraceIndex, NfContext context, int line) {
        // 提取 Lambda 参数列表
        List<Token> lambdaParamsTokens = new ArrayList<>(expTokens.subList(lparenIndex + 1, rparenIndex));

        // 提取 Lambda 体
        List<Token> lambdaBodyTokens = new ArrayList<>(expTokens.subList(lbraceIndex + 1, rbraceIndex));

        // 生成唯一的 Lambda 函数名
        String lambdaFuncName = NfContext.generateLambdaFunctionName("__lambda_return_");

        // 推断参数和返回类型（简化处理：都使用 Object）
        List<FunDefInfo.FunParameter> parameters = new ArrayList<>();
        List<String> paramNames = new ArrayList<>();

        for (Token token : lambdaParamsTokens) {
            if (token.type == TokenType.IDENTIFIER) {
                FunDefInfo.FunParameter param = new FunDefInfo.FunParameter();
                param.setName(token.value);
                param.setType("Object");  // 使用 Object 作为默认类型
                parameters.add(param);
                paramNames.add(token.value);
            }
        }

        List<String> returnTypes = new ArrayList<>();
        returnTypes.add("Object");

        // 解析 Lambda 体为语法节点（Lambda 体是函数边界）
        List<SyntaxNode> lambdaBodyNodes = NfSynta.buildLambdaBody(new ArrayList<>(lambdaBodyTokens));

        // 创建函数定义信息
        FunDefInfo funDefInfo = new FunDefInfo();
        funDefInfo.setFunctionName(lambdaFuncName);
        funDefInfo.setParameters(parameters);
        funDefInfo.setReturnTypes(returnTypes);
        funDefInfo.setBodyNodes(lambdaBodyNodes);

        // 注册函数定义到上下文
        context.addFunction(lambdaFuncName, funDefInfo);

        // 创建函数引用
        FunTypeInfo funTypeInfo = new FunTypeInfo();
        List<String> paramTypes = new ArrayList<>();
        for (FunDefInfo.FunParameter param : parameters) {
            paramTypes.add(param.getType());
        }
        funTypeInfo.setParameterTypes(paramTypes);
        funTypeInfo.setReturnType(returnTypes.get(0));

        // 捕获当前作用域的所有变量（闭包支持）
        java.util.Map<String, Object> capturedVariables = captureCurrentScopeVariables(context, paramNames);

        // 创建函数引用（支持闭包）
        FunRefInfo funRef = FunRefInfo.createLambda(funDefInfo, capturedVariables, context.getCurrentScopeId(), funTypeInfo);

        return funRef;
    }

    /**
     * 捕获当前作用域的所有变量（用于闭包）
     *
     * @param context 上下文
     * @param lambdaParamNames Lambda 参数名列表（需要排除）
     * @return 捕获的变量映射
     */
    private java.util.Map<String, Object> captureCurrentScopeVariables(NfContext context, List<String> lambdaParamNames) {
        java.util.Map<String, Object> capturedVars = new java.util.HashMap<>();

        // 获取当前作用域
        NfContextScope currentScope = context.getCurrentScope();
        if (currentScope == null) {
            return capturedVars;
        }

        // 使用 toMap() 方法获取所有变量
        java.util.Map<String, Object> allVars = currentScope.toMap();
        if (allVars != null) {
            for (java.util.Map.Entry<String, Object> entry : allVars.entrySet()) {
                String varName = entry.getKey();

                // 排除 Lambda 参数和系统内部变量
                if (!lambdaParamNames.contains(varName) && !varName.startsWith("$__")) {
                    Object varValue = entry.getValue();
                    if (varValue != null) {
                        // 只捕获非 null 的值
                        capturedVars.put(varName, varValue);
                    }
                }
            }
        }

        return capturedVars;
    }

    /**
     * 创建函数引用
     */
    private Object createFunctionRef(String funcName, NfContext context) {
        return NfCalculator.arithmetic(funcName, context);
    }

    @Override
    public String toString() {
        return TokenUtil.mergeToken(getValue()).toString();
    }
}


