package com.gitee.huanminabc.nullchain.language.syntaxNode.linenode;

import com.gitee.huanminabc.jcommon.multithreading.executor.ThreadFactoryUtil;
import com.gitee.huanminabc.nullchain.common.NullChainException;
import com.gitee.huanminabc.nullchain.common.NullConstants;
import com.gitee.huanminabc.nullchain.language.NfCalculator;
import com.gitee.huanminabc.nullchain.language.NfException;
import com.gitee.huanminabc.nullchain.language.NfScriptRegistry;
import com.gitee.huanminabc.nullchain.language.NfRun;
import com.gitee.huanminabc.nullchain.language.SyntaxValidator;
import com.gitee.huanminabc.nullchain.language.internal.NfContext;
import com.gitee.huanminabc.nullchain.language.internal.NfContextScope;
import com.gitee.huanminabc.nullchain.language.internal.NfContextScopeType;
import com.gitee.huanminabc.nullchain.language.internal.NfVariableInfo;
import com.gitee.huanminabc.nullchain.language.syntaxNode.LineSyntaxNode;
import com.gitee.huanminabc.nullchain.language.syntaxNode.SyntaxNode;
import com.gitee.huanminabc.nullchain.language.syntaxNode.SyntaxNodeFactory;
import com.gitee.huanminabc.nullchain.language.syntaxNode.SyntaxNodeType;
import com.gitee.huanminabc.nullchain.language.token.Token;
import com.gitee.huanminabc.nullchain.language.token.TokenType;
import com.gitee.huanminabc.nullchain.language.utils.SyntaxNodeUtil;
import com.gitee.huanminabc.nullchain.language.utils.TokenUtil;
import com.gitee.huanminabc.nullchain.task.NullTask;
import com.gitee.huanminabc.nullchain.task.NullTaskFactory;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;

import java.util.ArrayList;
import java.util.List;

/**
 * 导入语句节点
 *
 * 支持三种导入方式:
 * 1. 类型导入: import type com.xxx.Type 或 import type com.xxx.Type as Alias
 * 2. 任务导入: import task com.xxx.Task 或 import task com.xxx.Task as Alias
 * 3. NF脚本导入: import nf 名称1, 名称2 (支持多个名称，逗号分隔)
 *
 * @author huanmin
 * @date 2024/11/22
 */
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
@Data
public class ImportSyntaxNode extends LineSyntaxNode {

    /**
     * 导入类型枚举
     */
    public enum ImportType {
        TYPE,   // 类型导入
        TASK,   // 任务导入
        NF      // NF脚本导入
    }

    /**
     * 导入类型（type 或 task）
     */
    private ImportType importType;

    /**
     * 类全路径
     */
    private String classPath;

    /**
     * 导入的名称（类名或别名）
     */
    private String name;

    public ImportSyntaxNode() {
        super(SyntaxNodeType.IMPORT_EXP);
    }

    public ImportSyntaxNode(SyntaxNodeType type) {
        super(type);
    }

    @Override
    protected TokenType getTargetTokenType() {
        return TokenType.IMPORT;
    }

    @Override
    public boolean buildStatement(List<Token> tokens, List<SyntaxNode> syntaxNodeList) {
        int tokensSize = tokens.size();
        for (int i = 0; i < tokensSize; i++) {
            Token token = tokens.get(i);
            if (token.type == TokenType.IMPORT) {
                int endIndex = SyntaxNodeUtil.findLineEndIndex(tokens, i);
                List<Token> newToken = new ArrayList<>(tokens.subList(i + 1, endIndex));
                tokens.subList(i, endIndex).clear();
                SyntaxNodeUtil.removeComments(newToken);

                // 至少需要: import type com.xxx.ClassName (3个token) 或 import nf 名称1, 名称2
                if (newToken.size() < 2) {
                    throw new NfException("Line:{} ,import 语句错误,语法格式应为: import type/task/nf ... , syntax: import {}",
                        token.getLine(), TokenUtil.mergeToken(newToken).toString());
                }

                // 检查第二个token是 type、task 还是 nf
                Token secondToken = newToken.get(0);
                ImportType importKind;
                if (secondToken.type == TokenType.TYPE) {
                    importKind = ImportType.TYPE;
                } else if (secondToken.type == TokenType.TASK) {
                    importKind = ImportType.TASK;
                } else if (secondToken.type == TokenType.IDENTIFIER && "nf".equals(secondToken.value)) {
                    importKind = ImportType.NF;
                } else {
                    throw new NfException("Line:{} ,import 语句错误,import 后必须跟 type、task 或 nf 关键字 , syntax: import {}",
                        token.getLine(), TokenUtil.mergeToken(newToken).toString());
                }

                // 处理 NF 脚本导入（支持多个名称，逗号分隔，支持 as 别名）
                if (importKind == ImportType.NF) {
                    // 移除 nf 关键字，获取剩余部分
                    List<Token> nameTokens = new ArrayList<>(newToken.subList(1, newToken.size()));

                    // 解析脚本导入项列表（逗号分隔，支持 as 别名）
                    // 每个项格式：脚本名 或 脚本名 as 别名
                    List<ScriptImportInfo> scriptImports = new ArrayList<>();
                    List<Token> currentItem = new ArrayList<>();

                    for (Token t : nameTokens) {
                        if (t.type == TokenType.COMMA) {
                            if (!currentItem.isEmpty()) {
                                ScriptImportInfo importInfo = parseScriptImportItem(currentItem, token.getLine());
                                if (importInfo != null) {
                                    scriptImports.add(importInfo);
                                }
                                currentItem.clear();
                            }
                        } else if (t.type != TokenType.LINE_END) {
                            currentItem.add(t);
                        }
                    }

                    // 处理最后一项
                    if (!currentItem.isEmpty()) {
                        ScriptImportInfo importInfo = parseScriptImportItem(currentItem, token.getLine());
                        if (importInfo != null) {
                            scriptImports.add(importInfo);
                        }
                    }

                    if (scriptImports.isEmpty()) {
                        throw new NfException("Line:{} ,import nf 语句错误,必须指定至少一个脚本名称 , syntax: import {}",
                            token.getLine(), TokenUtil.mergeToken(newToken).toString());
                    }

                    // 为每个脚本导入创建一个 ImportSyntaxNode
                    for (ScriptImportInfo importInfo : scriptImports) {
                        ImportSyntaxNode importNode = new ImportSyntaxNode(SyntaxNodeType.IMPORT_EXP);
                        importNode.setValue(newToken);
                        importNode.setImportType(ImportType.NF);
                        importNode.setClassPath(importInfo.scriptName); // 使用 classPath 存储脚本注册名称
                        importNode.setName(importInfo.importName); // 使用 name 存储导入后的别名
                        importNode.setLine(token.getLine());
                        syntaxNodeList.add(importNode);
                    }

                    return true;
                }
                
                // 处理 TYPE 和 TASK 导入（原有逻辑）
                // 移除 type/task 关键字，获取剩余部分
                List<Token> classPathTokens = new ArrayList<>(newToken.subList(1, newToken.size()));

                // 查找 as 关键字位置
                int asIndex = -1;
                for (int j = 0; j < classPathTokens.size(); j++) {
                    if (classPathTokens.get(j).type == TokenType.AS) {
                        asIndex = j;
                        break;
                    }
                }

                String classPath;
                String alias = null;

                if (asIndex >= 0) {
                    // 有 as 别名
                    if (asIndex == 0) {
                        throw new NfException("Line:{} ,import 语句错误,as 前缺少类路径 , syntax: import {}",
                            token.getLine(), TokenUtil.mergeToken(newToken).toString());
                    }
                    if (classPathTokens.size() <= asIndex + 1) {
                        throw new NfException("Line:{} ,import 语句错误,as 后缺少别名 , syntax: import {}",
                            token.getLine(), TokenUtil.mergeToken(newToken).toString());
                    }
                    if (classPathTokens.get(asIndex + 1).type != TokenType.IDENTIFIER) {
                        throw new NfException("Line:{} ,import 语句错误,as 后必须是标识符 , syntax: import {}",
                            token.getLine(), TokenUtil.mergeToken(newToken).toString());
                    }

                    // 类路径部分（as 之前）
                    List<Token> pathTokens = new ArrayList<>(classPathTokens.subList(0, asIndex));
                    classPath = TokenUtil.mergeToken(pathTokens).toString();

                    // 别名（as 之后）
                    alias = classPathTokens.get(asIndex + 1).value;
                } else {
                    // 无 as 别名，使用类名
                    classPath = TokenUtil.mergeToken(classPathTokens).toString();
                }

                // 验证类是否存在
                if (importKind == ImportType.TASK) {
                    // 任务导入：不初始化加载，先验证目标类型是 NullTask
                    try {
                        NullTaskFactory.checkTaskClass(classPath);
                    } catch (NullChainException e) {
                        throw new NfException(e, "Line:{} ,import task 语句错误,任务类不可用: {}",
                            token.getLine(), classPath);
                    }
                } else {
                    try {
                        NfCalculator.resolveClass(classPath);
                    } catch (NfException e) {
                        throw new NfException(e, "Line:{} ,import {} 语句错误,找不到类", token.getLine(), classPath);
                    }
                }

                // 解析类名作为默认名称
                String simpleName = classPath.substring(classPath.lastIndexOf('.') + 1);
                String finalName = alias != null ? alias : simpleName;

                ImportSyntaxNode importNode = new ImportSyntaxNode(SyntaxNodeType.IMPORT_EXP);
                importNode.setValue(newToken);
                importNode.setImportType(importKind);
                importNode.setClassPath(classPath);
                importNode.setName(finalName);
                importNode.setLine(token.getLine());
                syntaxNodeList.add(importNode);

                return true;
            }
        }
        return false;
    }

    @Override
    public void run(NfContext context, SyntaxNode syntaxNode) {
        if (!(syntaxNode instanceof ImportSyntaxNode)) {
            throw new NfException("Line:{} ,import 节点类型错误", syntaxNode.getLine());
        }

        ImportSyntaxNode importNode = (ImportSyntaxNode) syntaxNode;
        String name = importNode.getName();
        String classPath = importNode.getClassPath();

        if (name == null || name.isEmpty()) {
            throw new NfException("Line:{} ,import 表达式名称不能为空 , syntax: {}",
                syntaxNode.getLine(), syntaxNode);
        }
        // NF类型导入不需要classPath，只有TYPE和TASK类型需要
        if (importNode.getImportType() != ImportType.NF) {
            if (classPath == null || classPath.isEmpty()) {
                throw new NfException("Line:{} ,import 表达式类路径不能为空 , syntax: {}",
                    syntaxNode.getLine(), syntaxNode);
            }
        }

        // 根据导入类型处理
        if (importNode.getImportType() == ImportType.TYPE) {
            // 类型导入 - 检查冲突
            String existingPath = context.getImportType(name);
            if (existingPath != null) {
                if (existingPath.equals(classPath)) {
                    // 重复导入同一个类，忽略
                    return;
                }
                throw new NfException("Line:{} ,import 类型冲突: 名称 '{}' 已被 {} 使用, 不能重复导入",
                    syntaxNode.getLine(), name, existingPath);
            }

            // 检查类型名称是否与已导入的任务冲突
            String existingTask = context.getTask(name);
            if (existingTask != null) {
                throw new NfException("Line:{} ,import type 错误,类型名称 '{}' 与已导入的任务 '{}' 冲突，请使用别名(as)避免冲突",
                    syntaxNode.getLine(), name, existingTask);
            }

            // 检查类型名称是否与已导入的NF脚本冲突
            if (context.hasImportedScript(name)) {
                throw new NfException("Line:{} ,import type 错误,类型名称 '{}' 与已导入的NF脚本冲突，请使用别名(as)避免冲突",
                    syntaxNode.getLine(), name);
            }

            context.addImport(name, classPath);
        } else if (importNode.getImportType() == ImportType.TASK) {
            // 任务导入 - 检查冲突
            String existingPath = context.getTask(name);
            if (existingPath != null) {
                if (existingPath.equals(classPath)) {
                    // 重复导入同一个任务，忽略
                    return;
                }
                throw new NfException("Line:{} ,import 任务冲突: 名称 '{}' 已被 {} 使用, 不能重复导入",
                    syntaxNode.getLine(), name, existingPath);
            }

            // 检查任务名称是否与已导入的类型冲突
            String existingType = context.getImportType(name);
            if (existingType != null) {
                throw new NfException("Line:{} ,import task 错误,任务名称 '{}' 与已导入的类型 '{}' 冲突，请使用别名(as)避免冲突",
                    syntaxNode.getLine(), name, existingType);
            }

            // 检查任务名称是否与已导入的NF脚本冲突
            if (context.hasImportedScript(name)) {
                throw new NfException("Line:{} ,import task 错误,任务名称 '{}' 与已导入的NF脚本冲突，请使用别名(as)避免冲突",
                    syntaxNode.getLine(), name);
            }

            // 先把任务注册到工厂，只有注册成功后才写入上下文别名，失败不留下半成品
            try {
                NullTask task = NullTaskFactory.getTask(classPath);
                if (task == null) {
                    NullTaskFactory.loadTaskByName(classPath);
                }
            } catch (NullChainException e) {
                throw new NfException(e, "Line:{} ,import 任务错误,任务类不可用: {}",
                    syntaxNode.getLine(), classPath);
            }

            context.addTask(name, classPath);
        } else if (importNode.getImportType() == ImportType.NF) {
            // NF脚本导入 - classPath 存储脚本注册名称，name 存储导入别名
            String scriptName = classPath; // 脚本注册名称（原始名称）
            String importName = name;      // 导入后的别名

            // 检查别名是否已被使用（重复导入检查）
            NfContextScope existingScope = context.getImportedScriptScope(importName);
            if (existingScope != null) {
                String boundScript = context.getImportedScriptName(importName);
                if (boundScript == null) {
                    // 兼容旧状态：已有作用域但没有脚本名映射，补记后保持幂等
                    context.addImportedScriptName(importName, scriptName);
                    return;
                }
                if (scriptName.equals(boundScript)) {
                    // 同一脚本重复使用同一别名导入，保持幂等
                    return;
                }
                throw new NfException("Line:{} ,import nf 冲突: 别名 '{}' 已绑定脚本 '{}'，不能再绑定脚本 '{}'",
                    syntaxNode.getLine(), importName, boundScript, scriptName);
            }

            // 检查别名是否与已导入的类型冲突
            String existingType = context.getImportType(importName);
            if (existingType != null) {
                throw new NfException("Line:{} ,import nf 错误,别名 '{}' 与已导入的类型 '{}' 冲突，请使用不同的别名",
                    syntaxNode.getLine(), importName, existingType);
            }

            // 检查别名是否与已导入的任务冲突
            String existingTask = context.getTask(importName);
            if (existingTask != null) {
                throw new NfException("Line:{} ,import nf 错误,别名 '{}' 与已导入的任务 '{}' 冲突，请使用不同的别名",
                    syntaxNode.getLine(), importName, existingTask);
            }

            // 验证脚本是否已注册（使用脚本注册名称）
            if (!NfScriptRegistry.hasScript(scriptName)) {
                throw new NfException("Line:{} ,import nf 错误,脚本 '{}' 未注册",
                    syntaxNode.getLine(), scriptName);
            }

            // 获取脚本的语法节点列表（使用脚本注册名称）
            List<SyntaxNode> scriptSyntaxNodes = NfScriptRegistry.getScriptSyntaxNodes(scriptName);
            if (scriptSyntaxNodes == null || scriptSyntaxNodes.isEmpty()) {
                throw new NfException("Line:{} ,import nf 错误,脚本 '{}' 的语法节点为空",
                    syntaxNode.getLine(), scriptName);
            }

            // 创建独立的 NfContext 执行脚本
            NfContext scriptContext = new NfContext();
            scriptContext.setPerformanceMonitor(context.getPerformanceMonitor());

            // 与主脚本执行链保持一致：先校验，再初始化上下文和超时控制
            SyntaxValidator.validate(scriptSyntaxNodes);
            NfContextScope scriptMainScope = NfRun.prepareContext(scriptContext, null, null);
            try {
                // 执行脚本语法节点（不调用NfRun.run，避免clear）
                SyntaxNodeFactory.executeAll(scriptSyntaxNodes, scriptContext);
            } finally {
                scriptContext.endExecution();
            }

            // 获取脚本执行后的全局作用域（此时还未clear）
            scriptMainScope = scriptContext.getMainScope();
            if (scriptMainScope == null) {
                throw new NfException("Line:{} ,import nf 错误,脚本 '{}' 执行后未找到全局作用域",
                    syntaxNode.getLine(), scriptName);
            }

            // 将脚本的全局作用域和上下文存储到当前上下文中，使用别名作为 key
            context.addImportedScriptScope(importName, scriptMainScope);
            context.addImportedScriptContext(importName, scriptContext);
            context.addImportedScriptName(importName, scriptName);
        }
    }

    /**
     * 脚本导入信息（内部类）
     * 用于存储脚本注册名称和导入别名
     */
    private static class ScriptImportInfo {
        String scriptName;  // 脚本注册名称（用于查找脚本）
        String importName;  // 导入别名（用于导入后的访问）

        ScriptImportInfo(String scriptName, String importName) {
            this.scriptName = scriptName;
            this.importName = importName;
        }
    }

    /**
     * 解析脚本导入项（支持 as 别名）
     * 格式：脚本名 或 脚本名 as 别名
     *
     * @param tokens 脚本导入项的 token 列表
     * @param line 行号（用于错误提示）
     * @return 脚本导入信息，如果解析失败返回 null
     */
    private ScriptImportInfo parseScriptImportItem(List<Token> tokens, int line) {
        if (tokens == null || tokens.isEmpty()) {
            return null;
        }

        // 查找 as 关键字位置
        int asIndex = -1;
        for (int i = 0; i < tokens.size(); i++) {
            if (tokens.get(i).type == TokenType.AS) {
                asIndex = i;
                break;
            }
        }

        String scriptName;
        String importName;

        if (asIndex >= 0) {
            // 有 as 别名
            if (asIndex == 0) {
                throw new NfException("Line:{} ,import nf 语句错误,as 前缺少脚本名称", line);
            }
            if (tokens.size() <= asIndex + 1) {
                throw new NfException("Line:{} ,import nf 语句错误,as 后缺少别名", line);
            }
            if (tokens.get(asIndex + 1).type != TokenType.IDENTIFIER) {
                throw new NfException("Line:{} ,import nf 语句错误,as 后必须是标识符", line);
            }

            // 脚本名称部分（as 之前）
            List<Token> scriptNameTokens = tokens.subList(0, asIndex);
            scriptName = TokenUtil.mergeToken(scriptNameTokens).toString().trim();

            // 别名（as 之后）
            importName = tokens.get(asIndex + 1).value;

            // 检查 as 后面是否有额外的 token
            if (tokens.size() > asIndex + 2) {
                throw new NfException("Line:{} ,import nf 语句错误,as 后有多余内容", line);
            }
        } else {
            // 无 as 别名，使用脚本名称作为导入名称
            scriptName = TokenUtil.mergeToken(tokens).toString().trim();
            importName = scriptName;
        }

        if (scriptName.isEmpty()) {
            throw new NfException("Line:{} ,import nf 语句错误,脚本名称不能为空", line);
        }

        return new ScriptImportInfo(scriptName, importName);
    }
}
