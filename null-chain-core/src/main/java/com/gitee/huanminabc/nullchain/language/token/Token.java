package com.gitee.huanminabc.nullchain.language.token;

import lombok.Data;

// 词法单元类

/**
 * @author huanmin
 * @date 2024/11/22
 */
@Data
public class Token {
    public TokenType type;
    public String value;
    //行号
    public Integer line;
    //起始列号（1 基，可选；由词法分析后置填充）
    public Integer column;
    //结束行号和列号（1 基，包含最后一个字符）
    public Integer endLine;
    public Integer endColumn;

    public Token(TokenType type, String value, Integer line) {
        this(type, value, line, null, null, null);
    }

    public Token(TokenType type, String value, Integer line, Integer column,
                 Integer endLine, Integer endColumn) {
        this.type = type;
        this.value = value;
        this.line = line;
        this.column = column;
        this.endLine = endLine;
        this.endColumn = endColumn;
    }

}