package com.gitee.huanminabc.nullchain.language;

import com.gitee.huanminabc.nullchain.language.diagnostic.NfDiagnostic;
import com.gitee.huanminabc.nullchain.language.diagnostic.NfDiagnosticCodes;
import com.gitee.huanminabc.nullchain.language.diagnostic.NfDiagnosticSeverity;
import com.gitee.huanminabc.nullchain.language.diagnostic.NfStaticAnalyzer;
import com.gitee.huanminabc.nullchain.language.internal.NfContext;
import com.gitee.huanminabc.nullchain.language.syntaxNode.SyntaxNode;
import com.gitee.huanminabc.nullchain.language.syntaxNode.SyntaxNodeAbs;
import com.gitee.huanminabc.nullchain.language.token.Token;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * NF 编译产物：一次编译，多次校验/执行。
 *
 * <p>编译阶段完成词法、语法、结构校验和最小静态分析；执行阶段可直接复用语法树，
 * 不再重复全量校验。默认 {@link #execute()} 每次创建新的 {@link NfContext}，
 * {@link #executeWithContext(NfContext, Logger, Map)} 显式接管调用方上下文并遵循
 * N5 的清理规则。</p>
 *
 * <p>静态检查目前只产生 warning，不改变执行结果；解析/结构错误仍会在执行前抛出。
 * 语法节点列表以只读视图暴露，调用方不应修改节点内容；并发执行测试覆盖了同一
 * 编译产物被多个线程同时执行的场景。</p>
 */
public final class NfProgram {

    private final String source;
    private final List<SyntaxNode> syntaxNodes;
    private final List<NfDiagnostic> diagnostics;
    private final RuntimeException compileFailure;

    private NfProgram(String source, List<SyntaxNode> syntaxNodes,
                      List<NfDiagnostic> diagnostics, RuntimeException compileFailure) {
        this.source = source;
        this.syntaxNodes = Collections.unmodifiableList(new ArrayList<>(syntaxNodes));
        this.diagnostics = Collections.unmodifiableList(new ArrayList<>(diagnostics));
        this.compileFailure = compileFailure;
    }

    /**
     * 编译脚本。语法/结构错误不会直接抛出，而是记录为 error 诊断；
     * 调用 {@link #execute()} 时再抛出原始异常，保持旧入口行为。
     */
    public static NfProgram compile(String source) {
        return compile(source, Collections.<String>emptySet());
    }

    /**
     * 编译脚本，并声明调用方已知的宿主变量/可调用名，减少保守未定义检查的误报。
     */
    public static NfProgram compile(String source, Set<String> knownVariables) {
        Objects.requireNonNull(source, "source");
        List<SyntaxNode> nodes = new ArrayList<>();
        try {
            List<Token> tokens = NfToken.tokens(source);
            nodes = NfSynta.buildMainStatement(tokens);
            SyntaxValidator.validate(nodes);
            List<NfDiagnostic> diagnostics = NfStaticAnalyzer.analyze(nodes, source, knownVariables);
            return new NfProgram(source, nodes, diagnostics, null);
        } catch (RuntimeException e) {
            // 解析器边界上仍可能有未包装的运行异常；compile 统一转为诊断，
            // 保留原始异常供 execute 抛出，避免把“编译失败”变成 compile 调用失败。
            List<NfDiagnostic> diagnostics = new ArrayList<>();
            if (e instanceof NfSyntaxException) {
                diagnostics.add(((NfSyntaxException) e).toDiagnostic(source));
            } else {
                String message = e.getMessage() == null ? e.toString() : e.getMessage();
                diagnostics.add(NfDiagnostic.error(NfDiagnosticCodes.SYNTAX_ERROR,
                    message, null, null, null, null, null));
            }
            return new NfProgram(source, nodes, diagnostics, e);
        }
    }

    public String getSource() {
        return source;
    }

    /**
     * 只读语法节点视图。节点本身由执行期共享，调用方不应修改。
     */
    public List<SyntaxNode> getSyntaxNodes() {
        return syntaxNodes;
    }

    public List<NfDiagnostic> getDiagnostics() {
        return diagnostics;
    }

    /**
     * 返回当前编译诊断；与 {@link #validateOnly()} 相同，不抛出诊断中的 error。
     */
    public List<NfDiagnostic> validate() {
        return diagnostics;
    }

    /**
     * 只做校验、不执行；返回诊断列表。
     */
    public List<NfDiagnostic> validateOnly() {
        return diagnostics;
    }

    public boolean hasErrors() {
        if (compileFailure != null) {
            return true;
        }
        for (NfDiagnostic diagnostic : diagnostics) {
            if (diagnostic.getSeverity() == NfDiagnosticSeverity.ERROR) {
                return true;
            }
        }
        return false;
    }

    public boolean isValid() {
        return !hasErrors();
    }

    /**
     * 使用新上下文执行一次。
     */
    public Object execute() {
        return execute(null, null);
    }

    public Object execute(Logger logger, Map<String, Object> mainSystemContext) {
        return executeWithContext(new NfContext(), logger, mainSystemContext, false);
    }

    public Object execute(Logger logger, Map<String, Object> mainSystemContext,
                          boolean enablePerformanceMonitoring) {
        return executeWithContext(new NfContext(), logger, mainSystemContext,
            enablePerformanceMonitoring);
    }

    /**
     * 使用调用方上下文执行一次。资源清理和上下文失效规则与 {@link NfRun#run} 一致。
     */
    public Object executeWithContext(NfContext context, Logger logger,
                                     Map<String, Object> mainSystemContext) {
        return executeWithContext(context, logger, mainSystemContext, false);
    }

    public Object executeWithContext(NfContext context, Logger logger,
                                     Map<String, Object> mainSystemContext,
                                     boolean enablePerformanceMonitoring) {
        Objects.requireNonNull(context, "context");
        if (compileFailure != null) {
            throw compileFailure;
        }
        for (NfDiagnostic diagnostic : diagnostics) {
            if (diagnostic.getSeverity() == NfDiagnosticSeverity.ERROR) {
                throw new NfException("NF 编译失败: {}", joinDiagnostics(diagnostics));
            }
        }
        return NfRun.runCompiled(syntaxNodes, context, logger, mainSystemContext,
            enablePerformanceMonitoring);
    }

    /**
     * 只读 AST 文本输出。
     */
    public String toTreeString() {
        StringBuilder builder = new StringBuilder();
        for (SyntaxNode node : syntaxNodes) {
            if (node instanceof SyntaxNodeAbs) {
                builder.append(((SyntaxNodeAbs) node).toTreeString());
            } else {
                builder.append("├─ ").append(node.getType()).append('\n');
            }
        }
        return builder.toString();
    }

    /**
     * 只读 AST JSON 输出。
     */
    public String toJsonString() {
        StringBuilder builder = new StringBuilder();
        builder.append("[");
        for (int i = 0; i < syntaxNodes.size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            SyntaxNode node = syntaxNodes.get(i);
            if (node instanceof SyntaxNodeAbs) {
                builder.append(((SyntaxNodeAbs) node).toJsonString());
            } else {
                builder.append("{\"type\":\"").append(node.getType()).append("\"}");
            }
        }
        builder.append("]");
        return builder.toString();
    }

    private static String joinDiagnostics(List<NfDiagnostic> diagnostics) {
        Set<String> lines = new LinkedHashSet<>();
        for (NfDiagnostic diagnostic : diagnostics) {
            if (diagnostic.getSeverity() == NfDiagnosticSeverity.ERROR) {
                lines.add(diagnostic.format());
            }
        }
        return String.join("; ", lines);
    }
}
