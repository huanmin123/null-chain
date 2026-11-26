package com.gitee.huanminabc.nullchain.language.diagnostic;

import java.util.Objects;

/**
 * 结构化 NF 诊断。
 *
 * <p>诊断同时服务人类阅读和工具消费：{@link #getMessage()} 是不带格式前缀的稳定描述，
 * {@link #getSnippet()} 是错误行原文，{@link #getCode()} 是稳定错误码。
 * 行号和列号均为 1 基；源码位置不可用时对应字段为 {@code null}。</p>
 */
public final class NfDiagnostic {

    private final NfDiagnosticSeverity severity;
    private final String code;
    private final String message;
    private final Integer line;
    private final Integer column;
    private final Integer endLine;
    private final Integer endColumn;
    private final String snippet;
    private final String suggestion;
    private final String symbol;

    public NfDiagnostic(NfDiagnosticSeverity severity, String code, String message,
                        Integer line, Integer column, Integer endLine, Integer endColumn,
                        String snippet, String suggestion, String symbol) {
        this.severity = Objects.requireNonNull(severity, "severity");
        this.code = code == null ? NfDiagnosticCodes.SYNTAX_ERROR : code;
        this.message = message == null ? "" : message;
        this.line = line;
        this.column = column;
        this.endLine = endLine;
        this.endColumn = endColumn;
        this.snippet = snippet;
        this.suggestion = suggestion;
        this.symbol = symbol;
    }

    public static NfDiagnostic error(String code, String message, Integer line, Integer column,
                                     String snippet, String suggestion, String symbol) {
        return new NfDiagnostic(NfDiagnosticSeverity.ERROR, code, message, line, column,
            line, column, snippet, suggestion, symbol);
    }

    public static NfDiagnostic warning(String code, String message, Integer line, Integer column,
                                       String snippet, String suggestion, String symbol) {
        return new NfDiagnostic(NfDiagnosticSeverity.WARNING, code, message, line, column,
            line, column, snippet, suggestion, symbol);
    }

    public NfDiagnosticSeverity getSeverity() {
        return severity;
    }

    public boolean isError() {
        return severity == NfDiagnosticSeverity.ERROR;
    }

    public String getCode() {
        return code;
    }

    public String getMessage() {
        return message;
    }

    public Integer getLine() {
        return line;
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

    public String getSnippet() {
        return snippet;
    }

    public String getSuggestion() {
        return suggestion;
    }

    public String getSymbol() {
        return symbol;
    }

    /**
     * 面向终端/日志的单行展示文本。
     */
    public String format() {
        StringBuilder builder = new StringBuilder();
        builder.append(severity).append(' ').append(code);
        if (line != null) {
            builder.append(" Line ").append(line);
            if (column != null) {
                builder.append(':').append(column);
            }
        }
        builder.append(": ").append(message);
        if (suggestion != null && !suggestion.isEmpty()) {
            builder.append("（建议: ").append(suggestion).append('）');
        }
        return builder.toString();
    }

    @Override
    public String toString() {
        return format();
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof NfDiagnostic)) {
            return false;
        }
        NfDiagnostic that = (NfDiagnostic) other;
        return severity == that.severity
            && Objects.equals(code, that.code)
            && Objects.equals(message, that.message)
            && Objects.equals(line, that.line)
            && Objects.equals(column, that.column)
            && Objects.equals(endLine, that.endLine)
            && Objects.equals(endColumn, that.endColumn)
            && Objects.equals(snippet, that.snippet)
            && Objects.equals(suggestion, that.suggestion)
            && Objects.equals(symbol, that.symbol);
    }

    @Override
    public int hashCode() {
        return Objects.hash(severity, code, message, line, column, endLine, endColumn,
            snippet, suggestion, symbol);
    }
}
