package com.gitee.huanminabc.nullchain.language.syntaxNode.linenode;

import com.gitee.huanminabc.nullchain.language.NfCalculator;
import com.gitee.huanminabc.nullchain.language.NfBreakException;
import com.gitee.huanminabc.nullchain.language.NfException;
import com.gitee.huanminabc.nullchain.language.NfReturnException;
import com.gitee.huanminabc.nullchain.language.internal.FunDefInfo;
import com.gitee.huanminabc.nullchain.language.internal.FunRefInfo;
import com.gitee.huanminabc.nullchain.language.internal.FunTypeInfo;
import com.gitee.huanminabc.nullchain.language.internal.FunTypeParser;
import com.gitee.huanminabc.nullchain.language.internal.NfContext;
import com.gitee.huanminabc.nullchain.language.internal.NfContextScope;
import com.gitee.huanminabc.nullchain.language.internal.NfContextScopeType;
import com.gitee.huanminabc.nullchain.language.internal.NfVariableInfo;
import com.gitee.huanminabc.nullchain.language.lambda.LambdaProxyFactory;
import com.gitee.huanminabc.nullchain.language.syntaxNode.LineSyntaxNode;
import com.gitee.huanminabc.nullchain.language.syntaxNode.SyntaxNode;
import com.gitee.huanminabc.nullchain.language.syntaxNode.SyntaxNodeFactory;
import com.gitee.huanminabc.nullchain.language.syntaxNode.SyntaxNodeType;
import com.gitee.huanminabc.nullchain.language.token.Token;
import com.gitee.huanminabc.nullchain.language.token.TokenType;
import com.gitee.huanminabc.nullchain.language.utils.SyntaxNodeUtil;
import com.gitee.huanminabc.nullchain.language.utils.TokenUtil;
import com.gitee.huanminabc.nullchain.language.NfSynta;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.extern.slf4j.Slf4j;

import java.lang.reflect.Array;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

/**
 * 函数调用语法节点
 *
 * <p>支持函数调用语法：函数名(参数列表)</p>
 * <p>函数调用可以出现在表达式中，返回值会被用于表达式计算</p>
 *
 * @author huanmin
 * @date 2024/11/22
 */
@Slf4j
@EqualsAndHashCode(callSuper = true)
@Data
public class FunCallSyntaxNode extends LineSyntaxNode {
    private static final Object METHOD_ARG_INCOMPATIBLE = new Object();
    private static final Object METHOD_NO_MATCH = new Object();

    /**
     * 方法选择缓存：只缓存与执行上下文无关的“目标类 + 方法名 + 静态性 + 参数类型”
     * 到 Method 的选择结果。函数式接口代理仍在每次调用时按当前上下文创建，
     * 不缓存绑定旧上下文的代理对象。key 使用 Class 身份，动态类加载器产生的新类
     * 不会命中旧条目；缓存有界，旧类按 LRU 淘汰，不参与新类的解析。
     */
    private static final Cache<MethodSelectionKey, Object> METHOD_SELECTION_CACHE =
        Caffeine.newBuilder().maximumSize(1024).build();


    public FunCallSyntaxNode() {
        super(SyntaxNodeType.FUN_CALL_EXP);
    }

    public FunCallSyntaxNode(SyntaxNodeType type) {
        super(type);
    }

    @Override
    protected TokenType getTargetTokenType() {
        // FunCallSyntaxNode重写了analystToken方法，此方法不会被调用
        return null;
    }

    /**
     * 分析Token是否可以解析为函数调用
     * 格式：IDENTIFIER LPAREN ... RPAREN 或 IDENTIFIER DOT IDENTIFIER LPAREN ... RPAREN（导入脚本的函数调用）
     */
    @Override
    public boolean analystToken(List<Token> tokens) {
        int size = tokens.size();
        if (size < 3) {
            return false;
        }
        // 检查是否是函数调用：
        // 1. IDENTIFIER LPAREN ... (普通函数调用)
        // 2. IDENTIFIER DOT IDENTIFIER LPAREN ... (导入脚本的函数调用)
        if (tokens.get(0).type == TokenType.IDENTIFIER && tokens.get(1).type == TokenType.LPAREN) {
            return true;
        }
        if (size >= 4 && 
            tokens.get(0).type == TokenType.IDENTIFIER && 
            tokens.get(1).type == TokenType.DOT &&
            tokens.get(2).type == TokenType.IDENTIFIER &&
            tokens.get(3).type == TokenType.LPAREN) {
            return true;
        }
        return false;
    }

    @Override
    public boolean buildStatement(List<Token> tokens, List<SyntaxNode> syntaxNodeList) {
        int tokensSize = tokens.size();
        for (int i = 0; i < tokensSize; i++) {
            Token token = tokens.get(i);

            // 判断是否是函数调用：
            // 1. IDENTIFIER LPAREN (普通函数调用)
            // 2. IDENTIFIER DOT IDENTIFIER LPAREN (导入脚本的函数调用)
            boolean isFunctionCall = false;
            int functionStartIndex = i;
            
            if (i + 1 < tokensSize && 
                token.type == TokenType.IDENTIFIER && 
                tokens.get(i + 1).type == TokenType.LPAREN) {
                // 普通函数调用
                isFunctionCall = true;
            } else if (i + 3 < tokensSize &&
                token.type == TokenType.IDENTIFIER &&
                tokens.get(i + 1).type == TokenType.DOT &&
                tokens.get(i + 2).type == TokenType.IDENTIFIER &&
                tokens.get(i + 3).type == TokenType.LPAREN) {
                // 导入脚本的函数调用
                isFunctionCall = true;
            }
            
            if (isFunctionCall) {
                // 找到右括号的位置
                int parenDepth = 1;
                int endIndex = functionStartIndex + (tokens.get(functionStartIndex + 1).type == TokenType.DOT ? 4 : 2);
                for (int j = endIndex; j < tokensSize; j++) {
                    Token t = tokens.get(j);
                    if (t.type == TokenType.LPAREN) {
                        parenDepth++;
                    } else if (t.type == TokenType.RPAREN) {
                        parenDepth--;
                        if (parenDepth == 0) {
                            endIndex = j + 1;
                            break;
                        }
                    }
                }
                
                // 记录结束下标, 用于截取和删除
                int lineEndIndex = SyntaxNodeUtil.findLineEndIndex(tokens, functionStartIndex);
                endIndex = Math.min(endIndex, lineEndIndex);
                
                // 截取函数调用语句的标记序列,不包含LINE_END
                List<Token> newToken = new ArrayList<>(tokens.subList(functionStartIndex, endIndex));
                // 删除已经解析的标记
                tokens.subList(functionStartIndex, endIndex).clear();

                // 去掉注释
                SyntaxNodeUtil.removeComments(newToken);
                FunCallSyntaxNode funCallNode = new FunCallSyntaxNode(SyntaxNodeType.FUN_CALL_EXP);
                funCallNode.setValue(newToken);
                // 设置行号
                funCallNode.setLine(token.getLine());
                syntaxNodeList.add(funCallNode);
                return true;
            }
        }
        return false;
    }

    /**
     * 执行函数调用
     * 
     * @param context 上下文
     * @param syntaxNode 语法节点
     * @return 函数返回值（单值或多值List）
     */
    public Object executeFunction(NfContext context, SyntaxNode syntaxNode) {
        List<Token> valueTokens = syntaxNode.getValue();
        if (valueTokens == null || valueTokens.isEmpty()) {
            throw new NfException("Line:{} ,函数调用tokens不能为空 , syntax: {}",
                syntaxNode.getLine(), syntaxNode);
        }

        // 解析函数名（支持普通函数、导入脚本函数和多级对象方法链）
        if (valueTokens.get(0).type != TokenType.IDENTIFIER) {
            throw new NfException("Line:{} ,函数调用语法错误，函数名必须是标识符 , syntax: {}",
                syntaxNode.getLine(), syntaxNode);
        }
        StringBuilder functionNameBuilder = new StringBuilder(valueTokens.get(0).value);
        int lparenIndex = 1;
        while (lparenIndex + 1 < valueTokens.size()
            && valueTokens.get(lparenIndex).type == TokenType.DOT
            && valueTokens.get(lparenIndex + 1).type == TokenType.IDENTIFIER) {
            functionNameBuilder.append('.').append(valueTokens.get(lparenIndex + 1).value);
            lparenIndex += 2;
        }
        String functionName = functionNameBuilder.toString();

        // 解析参数列表（先解析，因为脚本函数调用也需要参数）
        if (valueTokens.size() <= lparenIndex || valueTokens.get(lparenIndex).type != TokenType.LPAREN) {
            throw new NfException("Line:{} ,函数调用语法错误，函数名后必须是左括号'(' , syntax: {}",
                syntaxNode.getLine(), syntaxNode);
        }

        // 提取参数列表tokens（在括号内）
        List<Token> paramTokens = new ArrayList<>();
        int parenDepth = 1;
        
        for (int i = lparenIndex + 1; i < valueTokens.size(); i++) {
            Token token = valueTokens.get(i);
            if (token.type == TokenType.LPAREN) {
                parenDepth++;
            } else if (token.type == TokenType.RPAREN) {
                parenDepth--;
                if (parenDepth == 0) {
                    break;
                }
            }
            if (parenDepth > 0) {
                paramTokens.add(token);
            }
        }

        // 检查是否是导入脚本的函数调用（脚本名称.函数名）
        // 注意：只有当点号前面的标识符是已导入的脚本名称时，才认为是导入脚本的函数调用
        // 否则，应该作为普通的对象方法调用处理（通过 JEXL 表达式计算）
        String scriptName = null;
        String actualFunctionName = functionName;
        NfContext scriptContext = null;
        
        if (functionName.contains(".")) {
            // 解析脚本名称和函数名
            int dotIndex = functionName.indexOf('.');
            scriptName = functionName.substring(0, dotIndex);
            actualFunctionName = functionName.substring(dotIndex + 1);
            
            // 检查脚本是否已导入（只有已导入的脚本才认为是导入脚本的函数调用）
            if (context.hasImportedScript(scriptName)) {
                // 获取脚本的上下文
                scriptContext = context.getImportedScriptContext(scriptName);
                if (scriptContext == null) {
                    throw new NfException("Line:{} ,脚本 '{}' 的上下文不存在 , syntax: {}",
                        syntaxNode.getLine(), scriptName, syntaxNode);
                }
                
                // 从脚本上下文中获取函数定义
                FunDefInfo funDef = scriptContext.getFunction(actualFunctionName);
                if (funDef == null) {
                    throw new NfException("Line:{} ,脚本 '{}' 中未找到函数 {} , syntax: {}",
                        syntaxNode.getLine(), scriptName, actualFunctionName, syntaxNode);
                }
                
                // 使用脚本上下文执行函数
                return executeScriptFunction(scriptContext, scriptName, funDef, paramTokens, context, syntaxNode);
            }
            // 如果不是已导入的脚本，则作为普通的对象方法调用处理（通过 JEXL 表达式计算）
            // 这种情况下，需要将整个函数调用表达式（包括参数）转换为 JEXL 表达式并计算
            return executeObjectMethodCall(functionName, paramTokens, context, syntaxNode);
        }

        // 函数引用变量按词法作用域解析，避免命中其他函数的参数或局部引用
        FunRefInfo visibleFunRef = context.getVisibleFunRef(functionName);
        if (visibleFunRef != null) {
            return executeFunRef(context, visibleFunRef, paramTokens, syntaxNode);
        }

        // 普通函数调用（当前上下文的函数）；同名函数引用变量会遮蔽函数名
        FunDefInfo funDef = context.hasVisibleFunctionReference(functionName)
            ? null : context.getFunction(functionName);
        if (funDef == null) {
            throw new NfException("Line:{} ,函数 {} 未定义 , syntax: {}",
                syntaxNode.getLine(), functionName, syntaxNode);
        }

        // 检查函数体是否已定义
        if (funDef.getBodyNodes() == null) {
            throw new NfException("Line:{} ,函数 {} 的函数体未定义，可能函数定义还未执行 , syntax: {}",
                syntaxNode.getLine(), functionName, syntaxNode);
        }

        // 词法作用域：顶层函数体读取定义所在脚本的全局绑定，不读取调用者局部变量
        String parentScopeId = context.getMainScopeId();

        // 解析参数值（在函数作用域创建之前，使用调用时的作用域）
        List<Object> paramValues = parseParameterValues(paramTokens, context, syntaxNode.getLine());

        // 验证参数数量和类型
        validateParameters(funDef, paramValues, syntaxNode.getLine());

        // 创建函数作用域（使用解析参数之前保存的父作用域ID）
        String functionScopeId = NfContext.generateScopeId();
        NfContextScope functionScope = context.createScope(functionScopeId, parentScopeId, NfContextScopeType.ALL);

        // 保存当前作用域ID（用于恢复）
        String savedScopeId = context.getCurrentScopeId();
        
        try {
            // 切换到函数作用域
            context.switchScope(functionScopeId);

            // 设置函数参数
            setupFunctionParameters(functionScope, funDef, paramValues, context, functionName, syntaxNode.getLine(), syntaxNode);

            // 执行函数体
            executeFunctionBody(funDef, context, functionName, syntaxNode);

            // 获取返回值
            return getReturnValue(functionScope);

        } finally {
            // 恢复作用域
            context.switchScope(savedScopeId);
            // 清理函数作用域
            context.removeScope(functionScopeId);
        }
    }

    /**
     * 执行函数引用调用
     *
     * @param context 上下文
     * @param funRef 函数引用信息
     * @param paramTokens 参数tokens
     * @param syntaxNode 语法节点
     * @return 函数返回值
     */
    private Object executeFunRef(NfContext context, FunRefInfo funRef,
                                 List<Token> paramTokens, SyntaxNode syntaxNode) {
        // 如果是 Lambda，需要处理闭包变量
        if (funRef.isLambda()) {
            return executeLambda(context, funRef, paramTokens, syntaxNode);
        }

        // 如果是函数引用，直接调用引用的函数
        FunDefInfo funDef = funRef.getFunDefInfo();
        if (funDef == null) {
            throw new NfException("Line:{}, 函数引用的函数定义不存在 , syntax: {}",
                syntaxNode.getLine(), syntaxNode);
        }

        // 检查函数体是否已定义
        if (funDef.getBodyNodes() == null) {
            throw new NfException("Line:{}, 函数 {} 的函数体未定义 , syntax: {}",
                syntaxNode.getLine(), funRef.getFunctionName(), syntaxNode);
        }

        // 命名函数引用与直接调用使用同一词法作用域：定义方上下文的主作用域。
        // 参数仍然在调用方求值，函数体在定义方上下文中执行。定义方已清理时
        // 回退调用方上下文，避免 detached 回调或复用路径直接抛裸 IllegalStateException。
        NfContext ownerContext = funRef.getOwnerContext();
        NfContext executionContext = LambdaProxyFactory.isContextUsable(ownerContext)
            ? ownerContext : context;
        if (!LambdaProxyFactory.isContextUsable(executionContext)) {
            throw new NfException("Line:{} ,函数引用 {} 的定义方和调用方上下文均不可用 , syntax: {}",
                syntaxNode.getLine(), funRef.getFunctionName(), syntaxNode);
        }
        String parentScopeId = executionContext.getMainScopeId();

        // 解析参数值
        List<Object> paramValues = parseParameterValues(paramTokens, context, syntaxNode.getLine());

        // 验证参数数量和类型
        validateParameters(funDef, paramValues, syntaxNode.getLine());

        // 创建函数作用域
        String functionScopeId = NfContext.generateScopeId();
        NfContextScope functionScope = executionContext.createScope(
            functionScopeId, parentScopeId, NfContextScopeType.ALL);

        // 保存定义方上下文的当前作用域
        String savedScopeId = executionContext.getCurrentScopeId();
        boolean externalExecution = executionContext != context;
        try {
            if (externalExecution) {
                executionContext.startExecution();
            }

            // 切换到函数作用域
            executionContext.switchScope(functionScopeId);

            // 设置函数参数
            setupFunctionParameters(functionScope, funDef, paramValues, executionContext,
                funRef.getFunctionName(), syntaxNode.getLine(), syntaxNode);

            // 执行函数体
            executeFunctionBody(funDef, executionContext, funRef.getFunctionName(), syntaxNode);

            // 获取返回值
            return getReturnValue(functionScope);

        } finally {
            // 恢复作用域
            executionContext.switchScope(savedScopeId);
            // 清理函数作用域
            executionContext.removeScope(functionScopeId);
            if (externalExecution) {
                executionContext.endExecution();
            }
        }
    }

    /**
     * 执行 Lambda 表达式
     *
     * @param context 上下文
     * @param funRef Lambda 函数引用信息
     * @param paramTokens 参数tokens
     * @param syntaxNode 语法节点
     * @return Lambda 返回值
     */
    private Object executeLambda(NfContext context, FunRefInfo funRef,
                                 List<Token> paramTokens, SyntaxNode syntaxNode) {
        FunDefInfo funDef = funRef.getFunDefInfo();
        if (funDef == null || funDef.getBodyNodes() == null) {
            throw new NfException("Line:{}, Lambda 的函数体未定义 , syntax: {}",
                syntaxNode.getLine(), syntaxNode);
        }

        // 解析参数值
        List<Object> paramValues = parseParameterValues(paramTokens, context, syntaxNode.getLine());
        return LambdaProxyFactory.executeLambda(
            funRef,
            paramValues.toArray(new Object[0]),
            context,
            syntaxNode.getLine()
        );
    }

    /**
     * 执行导入脚本的函数
     * 
     * @param scriptContext 脚本的上下文
     * @param scriptName 脚本名称
     * @param funDef 函数定义
     * @param paramTokens 参数tokens
     * @param currentContext 当前上下文（用于解析参数值）
     * @param syntaxNode 语法节点
     * @return 函数返回值
     */
    private Object executeScriptFunction(NfContext scriptContext, String scriptName, FunDefInfo funDef,
                                         List<Token> paramTokens, NfContext currentContext, SyntaxNode syntaxNode) {
        // 解析参数值（使用当前上下文解析，因为参数可能引用当前脚本的变量）
        List<Object> paramValues = parseParameterValues(paramTokens, currentContext, syntaxNode.getLine());
        
        // 验证参数数量和类型
        validateParameters(funDef, paramValues, syntaxNode.getLine());
        
        // 创建函数作用域（使用脚本上下文，父作用域是脚本的全局作用域）
        String scriptMainScopeId = scriptContext.getMainScopeId();
        String functionScopeId = NfContext.generateScopeId();
        NfContextScope functionScope = scriptContext.createScope(functionScopeId, scriptMainScopeId, NfContextScopeType.ALL);
        
        // 保存脚本上下文的当前作用域ID（用于恢复）
        String savedScriptScopeId = scriptContext.getCurrentScopeId();
        
        try {
            scriptContext.startExecution();

            // 切换到函数作用域
            scriptContext.switchScope(functionScopeId);
            
            // 设置函数参数（使用脚本上下文和脚本名称）
            setupFunctionParameters(functionScope, funDef, paramValues, scriptContext, 
                scriptName + "." + funDef.getFunctionName(), syntaxNode.getLine(), syntaxNode, scriptName);
            
            // 执行函数体
            executeFunctionBody(funDef, scriptContext, scriptName + "." + funDef.getFunctionName(), syntaxNode, scriptName);
            
            // 获取返回值
            return getReturnValue(functionScope);
            
        } finally {
            // 恢复脚本上下文的作用域
            scriptContext.switchScope(savedScriptScopeId);
            // 清理函数作用域
            scriptContext.removeScope(functionScopeId);
            scriptContext.endExecution();
        }
    }

    /**
     * 执行对象方法调用（通过 JEXL 表达式计算）
     * 
     * <p>当函数调用包含点号但不是导入脚本的函数调用时，将其作为对象方法调用处理。
     * 例如：map.put("key", "value") 会被转换为 JEXL 表达式并计算。</p>
     * 
     * @param methodName 方法名（包含对象名和方法名，如 "map.put"）
     * @param paramTokens 参数 tokens
     * @param context 上下文
     * @param syntaxNode 语法节点
     * @return 方法调用的返回值
     */
    private Object executeObjectMethodCall(String methodName, List<Token> paramTokens, NfContext context, SyntaxNode syntaxNode) {
        List<Object> paramValues = parseParameterValues(paramTokens, context, syntaxNode.getLine());
        try {
            return invokeJavaMethod(methodName, paramValues, context, syntaxNode.getLine());
        } catch (NoSuchMethodException e) {
            if (containsFunRefArgument(paramValues)) {
                throw new NfException(e, "Line:{} ,Java方法 {} 未找到匹配签名（包含Lambda/FunRef参数） , syntax: {}",
                    syntaxNode.getLine(), methodName, syntaxNode);
            }
            return NfCalculator.arithmetic(buildMethodCallExpression(methodName, paramTokens), context);
        } catch (InvocationTargetException e) {
            Throwable targetException = e.getTargetException() != null ? e.getTargetException() : e;
            throw new NfException(targetException, "Line:{} ,Java方法 {} 调用失败: {} , syntax: {}",
                syntaxNode.getLine(), methodName, targetException.getMessage(), syntaxNode);
        } catch (NfException e) {
            throw e;
        } catch (Exception e) {
            throw new NfException(e, "Line:{} ,Java方法 {} 调用失败: {} , syntax: {}",
                syntaxNode.getLine(), methodName, e.getMessage(), syntaxNode);
        }
    }

    private Object invokeJavaMethod(String methodName, List<Object> paramValues, NfContext context, int line)
        throws InvocationTargetException, IllegalAccessException, NoSuchMethodException {
        ResolvedMethodTarget target = resolveMethodTarget(methodName, context, line);
        MethodMatch bestMatch = findBestMethodMatch(target, paramValues, context, line);
        if (bestMatch == null) {
            throw new NoSuchMethodException(methodName + "(" + paramValues + ")");
        }
        return bestMatch.method.invoke(target.targetObject, bestMatch.arguments);
    }

    private ResolvedMethodTarget resolveMethodTarget(String methodName, NfContext context, int line) {
        int dotIndex = methodName.lastIndexOf('.');
        if (dotIndex <= 0 || dotIndex == methodName.length() - 1) {
            throw new NfException("Line:{} ,Java方法调用格式错误: {}", line, methodName);
        }

        String targetPath = methodName.substring(0, dotIndex);
        String actualMethodName = methodName.substring(dotIndex + 1);
        int firstDot = targetPath.indexOf('.');
        String rootName = firstDot < 0 ? targetPath : targetPath.substring(0, firstDot);
        String propertyPath = firstDot < 0 ? "" : targetPath.substring(firstDot + 1);

        String importedType = context.getImportType(rootName);
        if (importedType != null) {
            if (!propertyPath.isEmpty()) {
                throw new NfException("Line:{} ,Java方法调用暂不支持导入类型的多级目标: {}", line, targetPath);
            }
            Class<?> targetClass = context.getResolvedImportClass(rootName, NfCalculator::resolveClass);
            if (targetClass == null) {
                targetClass = NfCalculator.resolveClass(importedType);
            }
            return new ResolvedMethodTarget(targetClass, null, actualMethodName, true);
        }

        NfVariableInfo variableInfo = context.getVariable(rootName);
        if (variableInfo == null) {
            throw new NfException("Line:{} ,Java方法调用目标 {} 不存在", line, rootName);
        }

        Object targetValue = variableInfo.getValue();
        if (targetValue == null) {
            throw new NfException("Line:{} ,Java方法调用目标 {} 为null", line, rootName);
        }

        if (!propertyPath.isEmpty()) {
            targetValue = resolvePropertyPath(targetValue, propertyPath, line, targetPath);
        }

        if (targetValue instanceof Class<?>) {
            return new ResolvedMethodTarget((Class<?>) targetValue, null, actualMethodName, true);
        }

        return new ResolvedMethodTarget(targetValue.getClass(), targetValue, actualMethodName, false);
    }

    private Object resolvePropertyPath(Object target, String propertyPath, int line, String fullPath) {
        Object current = target;
        for (String property : propertyPath.split("\\.")) {
            current = readProperty(current, property, line, fullPath);
        }
        return current;
    }

    private Object readProperty(Object target, String property, int line, String fullPath) {
        if (target == null) {
            throw new NfException("Line:{} ,Java方法调用目标 {} 的值为null", line, fullPath);
        }
        if (target instanceof java.util.Map<?, ?>) {
            java.util.Map<?, ?> map = (java.util.Map<?, ?>) target;
            if (!map.containsKey(property)) {
                throw new NfException("Line:{} ,Java方法调用目标 {} 缺少属性 {}", line, fullPath, property);
            }
            return map.get(property);
        }

        try {
            java.lang.reflect.Field field = target.getClass().getField(property);
            return field.get(target);
        } catch (NoSuchFieldException ignored) {
            // 继续尝试 getter
        } catch (IllegalAccessException e) {
            throw new NfException(e, "Line:{} ,Java方法调用目标 {} 读取属性 {} 失败", line, fullPath, property);
        }

        String suffix = Character.toUpperCase(property.charAt(0)) + property.substring(1);
        for (String getterName : new String[]{"get" + suffix, "is" + suffix}) {
            try {
                Method getter = target.getClass().getMethod(getterName);
                if (getter.getParameterTypes().length == 0 && getter.getReturnType() != void.class) {
                    return getter.invoke(target);
                }
            } catch (NoSuchMethodException ignored) {
                // 尝试下一个 getter
            } catch (InvocationTargetException e) {
                Throwable cause = e.getTargetException() != null ? e.getTargetException() : e;
                throw new NfException(cause, "Line:{} ,Java方法调用目标 {} 读取属性 {} 失败", line, fullPath, property);
            } catch (IllegalAccessException e) {
                throw new NfException(e, "Line:{} ,Java方法调用目标 {} 读取属性 {} 失败", line, fullPath, property);
            }
        }

        throw new NfException("Line:{} ,Java方法调用目标 {} 缺少可读属性 {}", line, fullPath, property);
    }

    private MethodMatch findBestMethodMatch(ResolvedMethodTarget target, List<Object> paramValues,
                                            NfContext context, int line) {
        MethodSelectionKey key = MethodSelectionKey.of(target, paramValues);
        Object cached = METHOD_SELECTION_CACHE.getIfPresent(key);
        if (cached == METHOD_NO_MATCH) {
            return null;
        }
        if (cached instanceof Method) {
            MethodMatch cachedMatch = buildMethodMatch((Method) cached, paramValues, context, line);
            if (cachedMatch != null) {
                return cachedMatch;
            }
        }

        MethodMatch bestMatch = null;
        for (Method method : target.targetClass.getMethods()) {
            if (!method.getName().equals(target.methodName)) {
                continue;
            }
            if (target.staticCall && !Modifier.isStatic(method.getModifiers())) {
                continue;
            }
            if (!target.staticCall && Modifier.isStatic(method.getModifiers())) {
                continue;
            }

            MethodMatch match = buildMethodMatch(method, paramValues, context, line);
            if (match == null) {
                continue;
            }
            if (bestMatch == null || match.score > bestMatch.score) {
                bestMatch = match;
            }
        }
        METHOD_SELECTION_CACHE.put(key, bestMatch == null ? METHOD_NO_MATCH : bestMatch.method);
        return bestMatch;
    }

    /**
     * 方法选择缓存键。参数只记录会影响重载选择的类别：运行时类、null、FunRefInfo。
     * 不记录参数值、临时变量名或 NfContext，避免缓存跨执行绑定旧状态。
     */
    private static final class MethodSelectionKey {
        private static final class NullArgumentType {
        }

        private final Class<?> targetClass;
        private final String methodName;
        private final boolean staticCall;
        private final List<Class<?>> argumentTypes;

        private MethodSelectionKey(Class<?> targetClass, String methodName, boolean staticCall,
                                   List<Class<?>> argumentTypes) {
            this.targetClass = targetClass;
            this.methodName = methodName;
            this.staticCall = staticCall;
            this.argumentTypes = argumentTypes;
        }

        private static MethodSelectionKey of(ResolvedMethodTarget target, List<Object> paramValues) {
            List<Class<?>> types = new ArrayList<>(paramValues.size());
            for (Object value : paramValues) {
                if (value == null) {
                    types.add(NullArgumentType.class);
                } else if (value instanceof FunRefInfo) {
                    types.add(FunRefInfo.class);
                } else {
                    types.add(value.getClass());
                }
            }
            return new MethodSelectionKey(target.targetClass, target.methodName,
                target.staticCall, types);
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof MethodSelectionKey)) {
                return false;
            }
            MethodSelectionKey that = (MethodSelectionKey) other;
            return staticCall == that.staticCall
                && targetClass == that.targetClass
                && methodName.equals(that.methodName)
                && argumentTypes.equals(that.argumentTypes);
        }

        @Override
        public int hashCode() {
            int result = System.identityHashCode(targetClass);
            result = 31 * result + methodName.hashCode();
            result = 31 * result + (staticCall ? 1 : 0);
            result = 31 * result + argumentTypes.hashCode();
            return result;
        }
    }

    private MethodMatch buildMethodMatch(Method method, List<Object> paramValues, NfContext context, int line) {
        Class<?>[] paramTypes = method.getParameterTypes();
        Object[] adaptedArgs = new Object[paramTypes.length];
        int score = 0;

        if (!method.isVarArgs()) {
            if (paramTypes.length != paramValues.size()) {
                return null;
            }
            for (int i = 0; i < paramTypes.length; i++) {
                AdaptedArgument adapted = adaptMethodArgument(paramValues.get(i), paramTypes[i], context, line);
                if (adapted == null) {
                    return null;
                }
                adaptedArgs[i] = adapted.value;
                score += adapted.score;
            }
            return new MethodMatch(method, adaptedArgs, score);
        }

        int fixedCount = paramTypes.length - 1;
        if (paramValues.size() < fixedCount) {
            return null;
        }

        for (int i = 0; i < fixedCount; i++) {
            AdaptedArgument adapted = adaptMethodArgument(paramValues.get(i), paramTypes[i], context, line);
            if (adapted == null) {
                return null;
            }
            adaptedArgs[i] = adapted.value;
            score += adapted.score;
        }

        Class<?> componentType = paramTypes[paramTypes.length - 1].getComponentType();
        int varArgCount = paramValues.size() - fixedCount;
        Object varArgArray = Array.newInstance(componentType, varArgCount);
        for (int i = 0; i < varArgCount; i++) {
            AdaptedArgument adapted = adaptMethodArgument(paramValues.get(fixedCount + i), componentType, context, line);
            if (adapted == null) {
                return null;
            }
            Array.set(varArgArray, i, adapted.value);
            score += adapted.score;
        }
        adaptedArgs[paramTypes.length - 1] = varArgArray;
        return new MethodMatch(method, adaptedArgs, score);
    }

    private AdaptedArgument adaptMethodArgument(Object value, Class<?> expectedType, NfContext context, int line) {
        if (value == null) {
            return expectedType.isPrimitive() ? null : new AdaptedArgument(null, 1);
        }

        if (value instanceof FunRefInfo && LambdaProxyFactory.isFunctionalInterface(expectedType)) {
            Object proxy = LambdaProxyFactory.createProxy((FunRefInfo) value, expectedType, context, line);
            return new AdaptedArgument(proxy, 5);
        }

        Class<?> actualType = value.getClass();
        if (!isTypeCompatible(actualType, expectedType)) {
            return null;
        }

        int score = expectedType.equals(actualType) ? 4 : 3;
        return new AdaptedArgument(value, score);
    }

    private boolean containsFunRefArgument(List<Object> paramValues) {
        for (Object paramValue : paramValues) {
            if (paramValue instanceof FunRefInfo) {
                return true;
            }
        }
        return false;
    }

    private String buildMethodCallExpression(String methodName, List<Token> paramTokens) {
        StringBuilder exprBuilder = new StringBuilder();
        exprBuilder.append(methodName).append("(");
        if (!paramTokens.isEmpty()) {
            StringBuilder paramExpr = TokenUtil.mergeToken(paramTokens);
            exprBuilder.append(paramExpr.toString().trim());
        }
        exprBuilder.append(")");
        return exprBuilder.toString();
    }

    private boolean isTypeCompatible(Class<?> actualType, Class<?> expectedType) {
        if (expectedType.equals(actualType)) {
            return true;
        }
        if (expectedType.isPrimitive()) {
            return isWrapperType(actualType, expectedType);
        }
        if (actualType.isPrimitive()) {
            return isWrapperType(expectedType, actualType);
        }
        return expectedType.isAssignableFrom(actualType);
    }

    private boolean isWrapperType(Class<?> wrapperType, Class<?> primitiveType) {
        if (primitiveType == int.class) {
            return wrapperType == Integer.class;
        }
        if (primitiveType == long.class) {
            return wrapperType == Long.class;
        }
        if (primitiveType == double.class) {
            return wrapperType == Double.class;
        }
        if (primitiveType == float.class) {
            return wrapperType == Float.class;
        }
        if (primitiveType == boolean.class) {
            return wrapperType == Boolean.class;
        }
        if (primitiveType == byte.class) {
            return wrapperType == Byte.class;
        }
        if (primitiveType == short.class) {
            return wrapperType == Short.class;
        }
        if (primitiveType == char.class) {
            return wrapperType == Character.class;
        }
        return false;
    }

    private static class ResolvedMethodTarget {
        private final Class<?> targetClass;
        private final Object targetObject;
        private final String methodName;
        private final boolean staticCall;

        private ResolvedMethodTarget(Class<?> targetClass, Object targetObject, String methodName, boolean staticCall) {
            this.targetClass = targetClass;
            this.targetObject = targetObject;
            this.methodName = methodName;
            this.staticCall = staticCall;
        }
    }

    private static class MethodMatch {
        private final Method method;
        private final Object[] arguments;
        private final int score;

        private MethodMatch(Method method, Object[] arguments, int score) {
            this.method = method;
            this.arguments = arguments;
            this.score = score;
        }
    }

    private static class AdaptedArgument {
        private final Object value;
        private final int score;

        private AdaptedArgument(Object value, int score) {
            this.value = value;
            this.score = score;
        }
    }

    /**
     * 解析参数值
     */
    private List<Object> parseParameterValues(List<Token> paramTokens, NfContext context, int line) {
        List<Object> paramValues = new ArrayList<>();

        if (paramTokens.isEmpty()) {
            return paramValues;
        }

        // 去掉注释
        SyntaxNodeUtil.removeComments(paramTokens);

        List<Token> currentParam = new ArrayList<>();
        int parenDepth = 0;      // 括号深度
        int braceDepth = 0;      // 大括号深度
        boolean inLambda = false; // 是否在 Lambda 表达式中

        for (Token token : paramTokens) {
            // 跳过换行token
            if (token.type == TokenType.LINE_END) {
                continue;
            }

            // 更新深度计数器
            if (token.type == TokenType.LPAREN) {
                parenDepth++;
            } else if (token.type == TokenType.RPAREN) {
                parenDepth--;
            } else if (token.type == TokenType.LBRACE) {
                braceDepth++;
            } else if (token.type == TokenType.RBRACE) {
                braceDepth--;
            } else if (token.type == TokenType.ARROW && parenDepth > 0 && braceDepth == 0) {
                // 检测到 Lambda 箭头，标记进入 Lambda 模式
                inLambda = true;
            }

            // 检查是否是参数分隔符（顶层逗号）
            if (token.type == TokenType.COMMA && parenDepth == 0 && braceDepth == 0 && !inLambda) {
                if (!currentParam.isEmpty()) {
                    // 计算当前参数表达式
                    Object value = parseParameterValue(currentParam, context, line);
                    paramValues.add(value);
                    currentParam.clear();
                    inLambda = false; // 重置 Lambda 标记
                }
            } else {
                currentParam.add(token);
            }
        }

        // 处理最后一个参数
        if (!currentParam.isEmpty()) {
            Object value = parseParameterValue(currentParam, context, line);
            paramValues.add(value);
        }

        return paramValues;
    }

    /**
     * 解析单个参数值
     */
    private Object parseParameterValue(List<Token> paramTokens, NfContext context, int line) {
        StringBuilder exp = TokenUtil.mergeToken(paramTokens);
        String expStr = exp.toString().trim();

        // 如果表达式是单个数字或字符串字面量，直接解析，避免调用arithmetic
        Object value = parseSimpleValue(paramTokens, expStr, context);
        if (value == null) {
            // 检查是否是 Lambda 表达式
            value = parseLambdaExpression(paramTokens, context, line);
            if (value == null) {
                // 特殊处理：如果参数只是单个标识符，检查是否是函数引用或已定义的函数
                // 这样可以支持直接传递函数名作为参数（如 apply(add, 10, 20)）
                if (paramTokens.size() == 1 && paramTokens.get(0).type == TokenType.IDENTIFIER) {
                    String identifier = paramTokens.get(0).value;
                    // 函数引用变量按词法作用域解析；普通同名变量继续走表达式求值
                    value = context.getVisibleFunRef(identifier);
                    if (value == null && !context.hasVisibleFunctionReference(identifier)
                        && context.hasFunction(identifier)) {
                        // 检查是否是已定义的函数（函数名也可以作为函数引用使用）
                        FunDefInfo funDef = context.getFunction(identifier);
                        value = FunRefInfo.createFunRef(identifier, funDef, null, context);
                    }
                }

                // 如果不是函数引用，使用 arithmetic 计算
                if (value == null) {
                    value = NfCalculator.arithmetic(expStr, context);
                }
            }
        }
        return value;
    }

    /**
     * 解析简单值（数字、字符串字面量等）
     * 如果参数是单个token且是字面量，直接解析，避免调用arithmetic
     */
    private Object parseSimpleValue(List<Token> tokens, String expStr, NfContext context) {
        if (tokens.size() == 1) {
            Token token = tokens.get(0);
            switch (token.type) {
                case INTEGER:
                    try {
                        return Integer.parseInt(token.value);
                    } catch (NumberFormatException e) {
                        return Long.parseLong(token.value);
                    }
                case FLOAT:
                    return Double.parseDouble(token.value);
                case STRING:
                    // 字符串token的value包含引号，需要去掉
                    String value = token.value;
                    if ((value.startsWith("\"") && value.endsWith("\"")) ||
                        (value.startsWith("'") && value.endsWith("'"))) {
                        return value.substring(1, value.length() - 1);
                    }
                    return value;
                case BOOLEAN:
                    return Boolean.parseBoolean(token.value);
                default:
                    // 不是简单值，返回null让调用者使用arithmetic
                    return null;
            }
        }
        // 多个token，不是简单值
        return null;
    }

    /**
     * 验证参数数量和类型
     */
    private void validateParameters(FunDefInfo funDef, List<Object> paramValues, int line) {
        List<FunDefInfo.FunParameter> parameters = funDef.getParameters();
        
        // 检查是否有可变参数
        boolean hasVarArgs = false;
        int fixedParamCount = parameters.size();
        for (FunDefInfo.FunParameter param : parameters) {
            if (param.isVarArgs()) {
                hasVarArgs = true;
                fixedParamCount = parameters.size() - 1;
                break;
            }
        }

        // 验证参数数量
        if (!hasVarArgs) {
            // 没有可变参数，参数数量必须完全匹配
            if (paramValues.size() != parameters.size()) {
                throw new NfException("Line:{} ,函数 {} 参数数量不匹配，期望 {} 个参数，实际 {} 个",
                    line, funDef.getFunctionName(), parameters.size(), paramValues.size());
            }
        } else {
            // 有可变参数，参数数量必须 >= 固定参数数量
            if (paramValues.size() < fixedParamCount) {
                throw new NfException("Line:{} ,函数 {} 参数数量不足，期望至少 {} 个参数，实际 {} 个",
                    line, funDef.getFunctionName(), fixedParamCount, paramValues.size());
            }
        }
    }

    @Override
    public void run(NfContext context, SyntaxNode syntaxNode) {
        // 执行函数调用，返回值会被存储到临时变量中
        // 注意：函数调用在表达式中时，返回值会被用于表达式计算
        // 这里我们执行函数调用，但返回值需要由调用者处理
        executeFunction(context, syntaxNode);
    }

    private static String describeValueType(Object value) {
        return value == null ? "null" : value.getClass().getSimpleName();
    }

    /**
     * 设置函数参数
     * 
     * @param functionScope 函数作用域
     * @param funDef 函数定义
     * @param paramValues 参数值列表
     * @param context 上下文（用于获取类型信息）
     * @param functionName 函数名称（用于错误信息）
     * @param line 行号
     * @param syntaxNode 语法节点
     */
    private void setupFunctionParameters(NfContextScope functionScope, FunDefInfo funDef, List<Object> paramValues,
                                        NfContext context, String functionName, int line, SyntaxNode syntaxNode) {
        setupFunctionParameters(functionScope, funDef, paramValues, context, functionName, line, syntaxNode, null);
    }

    /**
     * 设置函数参数（支持脚本函数）
     * 
     * @param functionScope 函数作用域
     * @param funDef 函数定义
     * @param paramValues 参数值列表
     * @param context 上下文（用于获取类型信息）
     * @param functionName 函数名称（用于错误信息）
     * @param line 行号
     * @param syntaxNode 语法节点
     * @param scriptName 脚本名称（可选，用于脚本函数的错误信息）
     */
    private void setupFunctionParameters(NfContextScope functionScope, FunDefInfo funDef, List<Object> paramValues,
                                        NfContext context, String functionName, int line, SyntaxNode syntaxNode, String scriptName) {
        List<FunDefInfo.FunParameter> parameters = funDef.getParameters();
        for (int i = 0; i < parameters.size(); i++) {
            FunDefInfo.FunParameter param = parameters.get(i);
            Object paramValue;
            
            if (param.isVarArgs()) {
                // 可变参数：将剩余的所有参数值组合成数组
                List<Object> varArgsValues = new ArrayList<>();
                for (int j = i; j < paramValues.size(); j++) {
                    varArgsValues.add(paramValues.get(j));
                }
                paramValue = varArgsValues;
            } else {
                // 普通参数
                if (i < paramValues.size()) {
                    paramValue = paramValues.get(i);
                } else {
                    if (scriptName != null) {
                        throw new NfException("Line:{} ,脚本 '{}' 的函数 {} 参数不足，期望至少 {} 个参数，实际 {} 个 , syntax: {}",
                            line, scriptName, funDef.getFunctionName(), i + 1, paramValues.size(), syntaxNode);
                    } else {
                        throw new NfException("Line:{} ,函数 {} 参数不足，期望至少 {} 个参数，实际 {} 个 , syntax: {}",
                            line, functionName, i + 1, paramValues.size(), syntaxNode);
                    }
                }
            }

            // 特殊处理 Fun<> 类型的参数
            // 检查类型是否以 Fun 开头（可能是 Fun, Fun<, Fun<?, : ?> 等）
            if (param.getType().trim().startsWith("Fun")) {
                // Fun<> 类型的参数，值应该是 FunRefInfo 对象
                if (paramValue instanceof FunRefInfo) {
                    FunRefInfo funRef = (FunRefInfo) paramValue;
                    // 标记为函数引用变量，让 JEXL 跳过它，由 FunCallSyntaxNode 处理
                    functionScope.addVariable(new NfVariableInfo(param.getName(), paramValue, FunRefInfo.class, true, funRef));
                    // 同步维护函数引用索引；运行时按函数作用域中的绑定解析
                    context.addFunRef(param.getName(), funRef);
                } else {
                    if (scriptName != null) {
                        throw new NfException("Line:{} ,脚本 '{}' 的函数 {} 参数 {} 期望 FunRefInfo 类型，实际是 {} , syntax: {}",
                            line, scriptName, funDef.getFunctionName(), param.getName(), describeValueType(paramValue), syntaxNode);
                    } else {
                        throw new NfException("Line:{} ,函数 {} 参数 {} 期望 FunRefInfo 类型，实际是 {} , syntax: {}",
                            line, functionName, param.getName(), describeValueType(paramValue), syntaxNode);
                    }
                }
            } else {
                // 普通类型的参数，需要查找导入的类型
                String importedTypeName = context.getImportType(param.getType());
                if (importedTypeName == null) {
                    if (scriptName != null) {
                        throw new NfException("Line:{} ,脚本 '{}' 的函数 {} 参数 {} 类型 {} 未找到 , syntax: {}",
                            line, scriptName, funDef.getFunctionName(), param.getName(), param.getType(), syntaxNode);
                    } else {
                        throw new NfException("Line:{} ,函数 {} 参数 {} 类型 {} 未找到 , syntax: {}",
                            line, functionName, param.getName(), param.getType(), syntaxNode);
                    }
                }

                // 尝试转换为 Java 类
                try {
                    Class<?> paramClass = context.getResolvedImportClass(param.getType(), NfCalculator::resolveClass);
                    if (paramClass == null) {
                        paramClass = NfCalculator.resolveClass(importedTypeName);
                    }

                    // 自动转换：如果参数类型是函数式接口，且参数值是 FunRefInfo，则自动创建代理
                    if (paramValue instanceof FunRefInfo && LambdaProxyFactory.isFunctionalInterface(paramClass)) {
                        FunRefInfo funRef = (FunRefInfo) paramValue;
                        log.info("自动转换 Lambda: {} -> {}", funRef, paramClass.getSimpleName());
                        paramValue = LambdaProxyFactory.createProxy(funRef, paramClass, context, line);
                    }

                    functionScope.addVariable(new NfVariableInfo(param.getName(), paramValue, paramClass));
                } catch (NfException e) {
                    if (scriptName != null) {
                        throw new NfException(e, "Line:{} ,脚本 '{}' 的函数 {} 参数 {} 类型 {} 类未找到 , syntax: {}",
                            line, scriptName, funDef.getFunctionName(), param.getName(), importedTypeName, syntaxNode);
                    } else {
                        throw new NfException(e, "Line:{} ,函数 {} 参数 {} 类型 {} 类未找到 , syntax: {}",
                            line, functionName, param.getName(), importedTypeName, syntaxNode);
                    }
                }
            }
        }
    }

    /**
     * 执行函数体
     * 
     * @param funDef 函数定义
     * @param context 上下文
     * @param functionName 函数名称（用于错误信息）
     * @param syntaxNode 语法节点
     */
    private void executeFunctionBody(FunDefInfo funDef, NfContext context, String functionName, SyntaxNode syntaxNode) {
        executeFunctionBody(funDef, context, functionName, syntaxNode, null);
    }

    /**
     * 执行函数体（支持脚本函数）
     * 
     * @param funDef 函数定义
     * @param context 上下文
     * @param functionName 函数名称（用于错误信息）
     * @param syntaxNode 语法节点
     * @param scriptName 脚本名称（可选，用于脚本函数的错误信息）
     */
    private void executeFunctionBody(FunDefInfo funDef, NfContext context, String functionName, SyntaxNode syntaxNode, String scriptName) {
        // 执行函数体
        List<SyntaxNode> bodyNodes = funDef.getBodyNodes();
        if (bodyNodes == null) {
            if (scriptName != null) {
                throw new NfException("Line:{} ,脚本 '{}' 的函数 {} 的函数体未定义 , syntax: {}",
                    syntaxNode.getLine(), scriptName, funDef.getFunctionName(), syntaxNode);
            } else {
                throw new NfException("Line:{} ,函数 {} 的函数体未定义 , syntax: {}",
                    syntaxNode.getLine(), functionName, syntaxNode);
            }
        }

        try {
            // 执行函数体内的所有语句
            // 如果遇到return语句，会抛出NfReturnException来提前终止
            SyntaxNodeFactory.executeAll(bodyNodes, context);
        } catch (NfReturnException e) {
            // 正常的函数返回，return语句已经将返回值存储到$__return__变量中
            // 这里捕获异常后继续获取返回值
        } catch (NfBreakException e) {
            // break 不能穿透函数边界；函数内自有循环会在循环节点内消费自己的 break
            throw new NfException("Line:{} ,break 不能跨函数边界使用", syntaxNode.getLine());
        }
    }

    /**
     * 获取函数返回值
     * 
     * @param functionScope 函数作用域
     * @return 返回值，如果没有return语句返回null
     */
    private Object getReturnValue(NfContextScope functionScope) {
        // 获取返回值
        NfVariableInfo returnVar = functionScope.getVariable("$__return__");
        if (returnVar == null) {
            // 没有return语句，返回null
            return null;
        }
        return returnVar.getValue();
    }

    /**
     * 尝试解析 Lambda 表达式
     * Lambda 表达式格式：(params) -> { body }
     *
     * @param tokens token 列表
     * @param context 上下文
     * @param line 行号
     * @return 如果是 Lambda 表达式，返回函数引用；否则返回 null
     */
    private FunRefInfo parseLambdaExpression(List<Token> tokens, NfContext context, int line) {
        if (tokens == null || tokens.size() < 5) {
            return null; // 至少需要 (, ), ->, { 这5个token
        }

        // 检查是否以 LPAREN 开头
        if (tokens.get(0).type != TokenType.LPAREN) {
            return null;
        }

        // 查找匹配的 RPAREN（Lambda 参数列表结束）
        int rparenIndex = -1;
        int depth = 1; // 括号深度
        for (int i = 1; i < tokens.size(); i++) {
            Token t = tokens.get(i);
            if (t.type == TokenType.LPAREN) {
                depth++;
            } else if (t.type == TokenType.RPAREN) {
                depth--;
                if (depth == 0) {
                    rparenIndex = i;
                    break;
                }
            }
        }

        if (rparenIndex == -1 || rparenIndex + 2 >= tokens.size()) {
            return null; // 找不到匹配的右括号
        }

        // 检查是否有 Lambda 箭头
        if (tokens.get(rparenIndex + 1).type != TokenType.ARROW) {
            return null;
        }

        // 检查是否有左大括号（Lambda 体开始）
        if (tokens.get(rparenIndex + 2).type != TokenType.LBRACE) {
            return null;
        }

        // 查找匹配的右大括号（Lambda 体结束）
        int lbraceIndex = rparenIndex + 2;
        int rbraceIndex = findMatchingRBrace(tokens, lbraceIndex);
        if (rbraceIndex == -1) {
            return null; // 找不到匹配的右大括号
        }

        // 这是一个 Lambda 表达式！创建匿名函数
        return createLambdaFunction(tokens, rparenIndex, lbraceIndex, rbraceIndex, context, line);
    }

    /**
     * 查找匹配的右大括号
     */
    private int findMatchingRBrace(List<Token> tokens, int lbraceIndex) {
        int depth = 1;
        for (int i = lbraceIndex + 1; i < tokens.size(); i++) {
            Token t = tokens.get(i);
            if (t.type == TokenType.LBRACE) {
                depth++;
            } else if (t.type == TokenType.RBRACE) {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        return -1;
    }

    /**
     * 创建 Lambda 函数定义和函数引用
     */
    private FunRefInfo createLambdaFunction(
            List<Token> tokens,
            int rparenIndex,
            int lbraceIndex,
            int rbraceIndex,
            NfContext context,
            int line
    ) {
        // 1. 提取 Lambda 参数名
        List<Token> lambdaParamsTokens = new ArrayList<>();
        for (int i = 1; i < rparenIndex; i++) {
            lambdaParamsTokens.add(tokens.get(i));
        }

        List<String> paramNames = new ArrayList<>();
        for (Token t : lambdaParamsTokens) {
            if (t.type == TokenType.IDENTIFIER) {
                paramNames.add(t.value);
            }
        }

        // 2. 提取 Lambda 体
        List<Token> lambdaBodyTokens = new ArrayList<>();
        for (int i = lbraceIndex + 1; i < rbraceIndex; i++) {
            lambdaBodyTokens.add(tokens.get(i));
        }

        // 3. 解析 Lambda 体为语法节点
        List<SyntaxNode> lambdaBodyNodes = NfSynta.buildLambdaBody(new ArrayList<>(lambdaBodyTokens));

        // 4. 生成唯一的 Lambda 函数名
        String lambdaFuncName = generateLambdaFunctionName();

        // 5. 构建 FunParameter 列表（没有类型信息，因为 Lambda 参数类型是从函数签名推断的）
        List<FunDefInfo.FunParameter> parameters = new ArrayList<>();
        for (String paramName : paramNames) {
            FunDefInfo.FunParameter param = new FunDefInfo.FunParameter();
            param.setName(paramName);
            param.setType("Object"); // 使用 Object 作为通用类型
            parameters.add(param);
        }

        // 6. 构建返回值类型列表（使用 Object 作为通用类型）
        List<String> returnTypes = new ArrayList<>();
        returnTypes.add("Object");

        // 7. 创建函数定义
        FunDefInfo funDefInfo = new FunDefInfo();
        funDefInfo.setFunctionName(lambdaFuncName);
        funDefInfo.setParameters(parameters);
        funDefInfo.setReturnTypes(returnTypes);
        funDefInfo.setBodyNodes(lambdaBodyNodes);

        // 8. 注册函数定义到上下文
        context.addFunction(lambdaFuncName, funDefInfo);

        // 9. 创建函数类型信息（用于运行时类型检查）
        FunTypeInfo funTypeInfo = new FunTypeInfo();
        funTypeInfo.setParameterTypes(new ArrayList<>());
        funTypeInfo.setReturnType("Object");

        // 10. 创建函数引用（无闭包支持）
        FunRefInfo funRef = FunRefInfo.createLambda(funDefInfo, null, context.getCurrentScopeId(), funTypeInfo);

        return funRef;
    }

    /**
     * 生成唯一的 Lambda 函数名
     */
    private String generateLambdaFunctionName() {
        return NfContext.generateLambdaFunctionName("__lambda_param_");
    }

    @Override
    public String toString() {
        return TokenUtil.mergeToken(getValue()).toString();
    }
}
