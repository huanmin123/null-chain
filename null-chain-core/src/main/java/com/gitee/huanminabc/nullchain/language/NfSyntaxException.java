package com.gitee.huanminabc.nullchain.language;

import com.gitee.huanminabc.nullchain.language.diagnostic.NfDiagnostic;
import com.gitee.huanminabc.nullchain.language.diagnostic.NfDiagnosticCodes;
import com.gitee.huanminabc.nullchain.language.token.Token;

/**
 * NF语法异常类
 * 
 * <p>专门用于语法解析阶段的异常，提供更详细的错误信息，包括：
 * <ul>
 *   <li>行号：错误发生的行号</li>
 *   <li>错误类型：语法错误的具体类型</li>
 *   <li>错误描述：详细的错误描述</li>
 *   <li>错误上下文：错误位置的代码片段</li>
 *   <li>建议信息：可能的修复建议</li>
 * </ul>
 * </p>
 * 
 * @author huanmin
 * @date 2024/11/22
 * @since 1.1.4
 */
public class NfSyntaxException extends NfException {
    
    /** 错误发生的行号 */
    private final Integer line;

    /** 错误起始列号（可选） */
    private final Integer column;

    /** 错误结束行号（可选） */
    private final Integer endLine;

    /** 错误结束列号（可选） */
    private final Integer endColumn;
    
    /** 错误类型 */
    private final String errorType;
    
    /** 错误上下文（错误位置的代码片段） */
    private final String context;
    
    /** 建议信息 */
    private final String suggestion;

    /** 不带格式前缀的原始错误描述 */
    private final String detailMessage;
    
    /**
     * 构造函数
     *
     * @param line 行号
     * @param errorType 错误类型
     * @param message 错误描述
     * @param context 错误上下文
     * @param suggestion 建议信息
     */
    public NfSyntaxException(Integer line, String errorType, String message, String context, String suggestion) {
        this(line, null, line, null, errorType, message, context, suggestion);
    }

    /**
     * 带完整源码位置的构造函数。
     */
    public NfSyntaxException(Integer line, Integer column, Integer endLine, Integer endColumn,
                             String errorType, String message, String context, String suggestion) {
        // 注意：这里传递空数组避免格式化处理，因为suggestion中可能包含代码示例如"for i in 1..10 {}"
        // 如果进行格式化会导致MissingFormatArgumentException
        super(buildErrorMessage(line, column, errorType, message, context, suggestion), new Object[0]);
        this.line = line;
        this.column = column;
        this.endLine = endLine;
        this.endColumn = endColumn;
        this.errorType = errorType;
        this.context = context;
        this.suggestion = suggestion;
        this.detailMessage = message;
    }
    
    /**
     * 构造函数（从Token构建）
     * 
     * @param token 发生错误的Token
     * @param errorType 错误类型
     * @param message 错误描述
     * @param suggestion 建议信息
     */
    public NfSyntaxException(Token token, String errorType, String message, String suggestion) {
        this(token != null ? token.getLine() : null,
             token != null ? token.getColumn() : null,
             token != null ? token.getEndLine() : null,
             token != null ? token.getEndColumn() : null,
             errorType, message,
             token != null ? token.getValue() : "", suggestion);
    }
    
    /**
     * 构造函数（简化版，只有行号和消息）
     * 
     * @param line 行号
     * @param message 错误描述
     */
    public NfSyntaxException(Integer line, String message) {
        this(line, "语法错误", message, "", "");
    }
    
    /**
     * 构建完整的错误消息
     * 
     * @param line 行号
     * @param errorType 错误类型
     * @param message 错误描述
     * @param context 错误上下文
     * @param suggestion 建议信息
     * @return 格式化的错误消息
     */
    private static String buildErrorMessage(Integer line, Integer column, String errorType, String message,
                                           String context, String suggestion) {
        StringBuilder sb = new StringBuilder();
        
        // 行号信息：保持既有消息格式，列号只通过结构化访问器暴露
        if (line != null) {
            sb.append("Line ").append(line).append(": ");
        }
        
        // 错误类型
        if (errorType != null && !errorType.isEmpty()) {
            sb.append("[").append(errorType).append("] ");
        }
        
        // 错误描述
        sb.append(message);
        
        // 错误上下文
        if (context != null && !context.isEmpty()) {
            sb.append("\n  位置: ").append(context);
        }
        
        // 建议信息
        if (suggestion != null && !suggestion.isEmpty()) {
            sb.append("\n  建议: ").append(suggestion);
        }
        
        return sb.toString();
    }
    
    /**
     * 获取行号
     * 
     * @return 行号
     */
    public Integer getLine() {
        return line;
    }
    
    /**
     * 获取错误类型
     * 
     * @return 错误类型
     */
    public String getErrorType() {
        return errorType;
    }
    
    /**
     * 获取错误上下文
     * 
     * @return 错误上下文
     */
    public String getContext() {
        return context;
    }
    
    /**
     * 获取建议信息
     * 
     * @return 建议信息
     */
    public String getSuggestion() {
        return suggestion;
    }

    public Integer getColumn() {
        return column;
    }

    public Integer getEndLine() {
        return endLine;
    }

    public Integer getEndColumn() {
        return endColumn;
    }

    /**
     * 获取不带格式前缀的原始错误描述。
     */
    public String getDetailMessage() {
        return detailMessage;
    }

    /**
     * 转换为结构化错误诊断。
     */
    public NfDiagnostic toDiagnostic() {
        return toDiagnostic(null);
    }

    /**
     * 转换为结构化错误诊断，并在有源码时补充错误行原文。
     *
     * @param source 原始脚本，可为 null
     */
    public NfDiagnostic toDiagnostic(String source) {
        // 有源码时优先使用错误行原文；结构化异常自带的 context 仅在源码不可用时兜底
        String snippet = source != null && line != null ? readLine(source, line) : null;
        if (snippet == null || snippet.isEmpty()) {
            snippet = context;
        }
        return new NfDiagnostic(
            com.gitee.huanminabc.nullchain.language.diagnostic.NfDiagnosticSeverity.ERROR,
            resolveDiagnosticCode(),
            detailMessage == null || detailMessage.isEmpty() ? getMessage() : detailMessage,
            line, column, endLine, endColumn,
            snippet, suggestion, null);
    }

    private String resolveDiagnosticCode() {
        if (errorType == null) {
            return NfDiagnosticCodes.SYNTAX_ERROR;
        }
        if (errorType.contains("控制流") || errorType.contains("return")) {
            return NfDiagnosticCodes.CONTROL_FLOW;
        }
        if (errorType.contains("变量重复")) {
            return NfDiagnosticCodes.DUPLICATE_VARIABLE;
        }
        if (errorType.contains("函数重复")) {
            return NfDiagnosticCodes.DUPLICATE_FUNCTION;
        }
        if (errorType.contains("函数定义位置")) {
            return NfDiagnosticCodes.FUNCTION_DEFINITION_POSITION;
        }
        return NfDiagnosticCodes.SYNTAX_ERROR;
    }

    private static String readLine(String source, int line) {
        int currentLine = 1;
        int start = 0;
        for (int i = 0; i <= source.length(); i++) {
            if (i == source.length() || source.charAt(i) == '\n') {
                if (currentLine == line) {
                    return source.substring(start, i).trim();
                }
                currentLine++;
                start = i + 1;
            }
        }
        return null;
    }
}

