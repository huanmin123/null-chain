package com.gitee.huanminabc.nullchain.language;

import com.gitee.huanminabc.nullchain.language.token.*;

import java.util.ArrayList;
import java.util.List;

/*
  解析Token (词法分析器)
 */

/**
 * NF脚本词法分析器
 * 将源代码解析为Token序列
 *
 * @author huanmin
 * @date 2024/11/22
 */
public class NfToken {

    /**
     * 括号匹配检测
     * 只检查结构性括号 {}[]() 是否匹配
     * 注：字符串和注释中的引号由词法分析器正确处理，无需在此处检查
     *
     * @param input 输入的脚本内容
     * @throws NfException 如果括号不匹配
     */
    public static void checkBrackets(String input) {
        int length = input.length();
        int count1 = 0; // {}
        int count2 = 0; // []
        int count3 = 0; // ()

        for (int i = 0; i < length; i++) {
            char currentChar = input.charAt(i);

            // 跳过字符串和注释中的字符（简单处理）
            // 注意：这只是预检，完整的字符串处理在词法分析阶段
            if (currentChar == '/' && i + 1 < length && input.charAt(i + 1) == '/') {
                i += 2;
                while (i < length && input.charAt(i) != '\n') {
                    i++;
                }
                continue;
            }
            if (currentChar == '`' && i + 2 < length &&
                input.charAt(i + 1) == '`' && input.charAt(i + 2) == '`') {
                i += 3;
                while (i + 2 < length) {
                    if (input.charAt(i) == '`' && input.charAt(i + 1) == '`' && input.charAt(i + 2) == '`') {
                        i += 2;
                        break;
                    }
                    i++;
                }
                continue;
            }
            if (currentChar == '"') {
                // 跳过双引号字符串内容（处理转义）
                i++;
                while (i < length) {
                    char c = input.charAt(i);
                    if (c == '\\' && i + 1 < length) {
                        // 转义字符，跳过下一个字符
                        i += 2;
                        continue;
                    }
                    if (c == '"') {
                        break;
                    }
                    i++;
                }
                continue;
            }
            if (currentChar == '\'') {
                // 跳过单引号字符串内容（处理转义）
                i++;
                while (i < length) {
                    char c = input.charAt(i);
                    if (c == '\\' && i + 1 < length) {
                        // 转义字符，跳过下一个字符
                        i += 2;
                        continue;
                    }
                    if (c == '\'') {
                        break;
                    }
                    i++;
                }
                continue;
            }

            // 检查结构性括号
            if (currentChar == '{') {
                count1++;
            } else if (currentChar == '}') {
                count1--;
            } else if (currentChar == '[') {
                count2++;
            } else if (currentChar == ']') {
                count2--;
            } else if (currentChar == '(') {
                count3++;
            } else if (currentChar == ')') {
                count3--;
            }
        }

        if (count1 != 0 || count2 != 0 || count3 != 0) {
            throw new NfException("括号不匹配: {}[]()");
        }
    }


    /**
     * 构建Token序列
     *
     * @param input 输入的脚本内容
     * @return Token列表
     * @throws NfException 如果语法错误
     */
    public static List<Token> tokens(String input) {
        //检查{} [] () 是否匹配, 不然会出现死循环
        checkBrackets(input);
        List<Token> tokens = new ArrayList<>();
        int i = 0;
        int length = input.length();
        //行号
        int line = 1;
        while (i < length) {
            char currentChar = input.charAt(i);
            // 记录行号（只有换行符才增加行号）
            if (currentChar == '\n') {
                line++;
                i++;
                tokens.add(new Token(TokenType.LINE_END, "", line));
                continue;
            }
            // 分号单独处理，不增加行号
            if (currentChar == ';') {
                i++;
                tokens.add(new Token(TokenType.LINE_END, "", line));
                continue;
            }

            // 判断是否是空白字符,是的话直接跳过
            if (Character.isWhitespace(currentChar)) {
                i++;
                continue;
            }
            //如果是注释（//）
            if (currentChar == '/' && i + 1 < length && input.charAt(i + 1) == '/') {
                i = CommentToken.comment(input, i, tokens, line);
                continue;
            }
            // 处理标识符、关键字和常量
            // 支持 $ 前缀的系统变量（如 $preValue、$params、$threadFactoryName）
            if (Character.isLetter(currentChar) || currentChar == '_' || currentChar == '$') {
                i = IdentifierToken.identifier(input, currentChar, i, tokens, line);
                continue;
            }
            // 处理数字
            if (Character.isDigit(currentChar)) {
                i = NumberToken.number(input, currentChar, i, tokens, line);
                continue;
            }
            // 处理模板字符串（``` 开头，必须在普通字符串之前检测）
            if (currentChar == '`' && i + 2 < length &&
                input.charAt(i + 1) == '`' && input.charAt(i + 2) == '`') {
                int tokenStart = i;
                i = StringToken.templateString(input, i, tokens, line);
                // 模板字符串可以跨行，后续 token 的行号必须跟随实际源码
                line += countNewlines(input, tokenStart, i);
                continue;
            }
            // 处理字符串（支持双引号和单引号）
            if (currentChar == '"' || currentChar == '\'') {
                int tokenStart = i;
                i = StringToken.string(input, i, tokens, line);
                line += countNewlines(input, tokenStart, i);
                continue;
            }
            // 处理运算符
            i = OperatorToken.operator(input, length, currentChar, i, tokens, line);
        }
        assignSourcePositions(input, tokens);
        return tokens;
    }

    private static int countNewlines(String input, int from, int to) {
        int count = 0;
        for (int i = from; i < to && i < input.length(); i++) {
            if (input.charAt(i) == '\n') {
                count++;
            }
        }
        return count;
    }

    /**
     * 词法分析后置填充 1 基列号和结束位置。
     *
     * <p>Token 的构造点分散在多个词法辅助类中，这里按源码顺序统一回填，
     * 避免为了列号修改所有构造点。字符串、模板字符串和注释按原始源码边界扫描，
     * 因此转义字符不会影响列号。人工构造的 Token 没有 token 序列位置时保持 null。</p>
     */
    private static void assignSourcePositions(String input, List<Token> tokens) {
        if (input == null || tokens.isEmpty()) {
            return;
        }
        int[] lineStarts = buildLineStarts(input);
        int cursor = 0;
        for (Token token : tokens) {
            if (token == null || token.type == null || token.line == null) {
                continue;
            }
            if (token.type == TokenType.LINE_END) {
                // 分号也会生成 LINE_END；从 cursor 向后探测实际分号，
                // 避免把分号当成行尾而让同一行后续 token 的列号停在分号前。
                int probe = cursor;
                while (probe < input.length()
                    && input.charAt(probe) != '\n'
                    && Character.isWhitespace(input.charAt(probe))) {
                    probe++;
                }
                if (probe < input.length() && input.charAt(probe) == ';') {
                    int lineStart = safeLineStart(lineStarts, token.line);
                    token.column = probe - lineStart + 1;
                    token.endLine = token.line;
                    token.endColumn = token.column;
                    cursor = probe + 1;
                } else {
                    token.column = 1;
                    token.endLine = token.line;
                    token.endColumn = 1;
                    cursor = probe < input.length() && input.charAt(probe) == '\n'
                        ? probe + 1 : Math.max(cursor, probe);
                }
                continue;
            }

            int lineStart = safeLineStart(lineStarts, token.line);
            int start = Math.max(cursor, lineStart);
            while (start < input.length() && Character.isWhitespace(input.charAt(start))) {
                start++;
            }
            if (start >= input.length()) {
                start = Math.max(cursor, lineStart);
            }

            int end = findTokenEnd(input, start, token);
            if (end < start) {
                end = start;
            }
            int startColumn = start - lineStart + 1;
            token.column = startColumn;
            int endLine = token.line;
            int endLineStart = lineStart;
            for (int i = start; i < end; i++) {
                if (input.charAt(i) == '\n') {
                    endLine++;
                    endLineStart = i + 1;
                }
            }
            token.endLine = endLine;
            token.endColumn = Math.max(1, end - endLineStart);
            cursor = Math.max(cursor, end);
        }
    }

    private static int[] buildLineStarts(String input) {
        int lineCount = 1;
        for (int i = 0; i < input.length(); i++) {
            if (input.charAt(i) == '\n') {
                lineCount++;
            }
        }
        int[] lineStarts = new int[lineCount + 1];
        lineStarts[1] = 0;
        int line = 1;
        for (int i = 0; i < input.length(); i++) {
            if (input.charAt(i) == '\n') {
                line++;
                lineStarts[line] = i + 1;
            }
        }
        return lineStarts;
    }

    private static int safeLineStart(int[] lineStarts, int line) {
        if (line <= 0) {
            return 0;
        }
        if (line >= lineStarts.length) {
            return lineStarts[lineStarts.length - 1];
        }
        return lineStarts[line];
    }

    private static int findTokenEnd(String input, int start, Token token) {
        if (start >= input.length()) {
            return start;
        }
        if (token.type == TokenType.COMMENT) {
            int end = start;
            if (end + 1 < input.length() && input.charAt(end) == '/' && input.charAt(end + 1) == '/') {
                end += 2;
            }
            while (end < input.length() && input.charAt(end) != '\n') {
                end++;
            }
            return end;
        }
        if (token.type == TokenType.STRING) {
            char quote = input.charAt(start);
            if (quote == '"' || quote == '\'') {
                int end = start + 1;
                while (end < input.length()) {
                    char current = input.charAt(end);
                    if (current == '\\' && end + 1 < input.length()) {
                        end += 2;
                        continue;
                    }
                    end++;
                    if (current == quote) {
                        break;
                    }
                }
                return end;
            }
        }
        if (token.type == TokenType.TEMPLATE_STRING) {
            int end = start;
            if (end + 2 < input.length() && input.startsWith("```", end)) {
                end += 3;
                int close = input.indexOf("```", end);
                return close < 0 ? input.length() : close + 3;
            }
        }
        String value = token.value;
        if (value != null && !value.isEmpty() && input.startsWith(value, start)) {
            return start + value.length();
        }
        if (token.type == TokenType.IDENTIFIER || isKeywordToken(token.type)) {
            int end = start;
            while (end < input.length() && Character.isJavaIdentifierPart(input.charAt(end))) {
                end++;
            }
            return end;
        }
        if (token.type == TokenType.INTEGER || token.type == TokenType.FLOAT) {
            int end = start;
            while (end < input.length()
                && (Character.isDigit(input.charAt(end)) || input.charAt(end) == '.')) {
                end++;
            }
            return end;
        }
        return start + 1;
    }

    private static boolean isKeywordToken(TokenType type) {
        switch (type) {
            case IMPORT:
            case TYPE:
            case TASK:
            case AS:
            case VAR:
            case RUN:
            case IF:
            case ELSE:
            case SWITCH:
            case CASE:
            case DEFAULT:
            case WHILE:
            case DO:
            case FOR:
            case IN:
            case RANGE:
            case EXPORT:
            case TRUE:
            case FALSE:
            case AND:
            case OR:
            case BREAK:
            case BREAK_ALL:
            case CONTINUE:
            case ECHO:
            case NEW:
            case INSTANCEOF:
            case FUN:
            case FUN_TYPE:
            case RETURN:
            case GLOBAL:
                return true;
            default:
                return false;
        }
    }


    /**
     * 去掉开头的换行
     * 如果列表为空，直接返回，避免IndexOutOfBoundsException
     *
     * @param tokens Token列表
     */
    public static void skipLineEnd(List<Token> tokens) {
        // 如果列表为空，直接返回，避免IndexOutOfBoundsException
        if (tokens == null || tokens.isEmpty()) {
            return;
        }
        int removeCount = 0;
        int size = tokens.size();
        while (removeCount < size && tokens.get(removeCount).type == TokenType.LINE_END) {
            removeCount++;
        }
        if (removeCount > 0) {
            tokens.subList(0, removeCount).clear();
        }
    }

}
