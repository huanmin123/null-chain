package com.gitee.huanminabc.nullchain.language.syntaxNode.linenode;

import com.gitee.huanminabc.nullchain.common.NullConstants;
import com.gitee.huanminabc.nullchain.language.NfCalculator;
import com.gitee.huanminabc.nullchain.language.NfException;
import com.gitee.huanminabc.nullchain.language.internal.NfContext;
import com.gitee.huanminabc.nullchain.language.internal.NfContextScope;
import com.gitee.huanminabc.nullchain.language.internal.NfVariableInfo;
import com.gitee.huanminabc.nullchain.language.syntaxNode.LineSyntaxNode;
import com.gitee.huanminabc.nullchain.language.syntaxNode.SyntaxNode;
import com.gitee.huanminabc.nullchain.language.syntaxNode.SyntaxNodeType;
import com.gitee.huanminabc.nullchain.language.token.Token;
import com.gitee.huanminabc.nullchain.language.token.TokenType;
import com.gitee.huanminabc.nullchain.language.utils.SyntaxNodeUtil;
import com.gitee.huanminabc.nullchain.language.utils.TokenUtil;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/*
  echo语句 例如: echo "测试打印: ","____","123:{c}",\t,c,\t,123
  每次打印一行, 多个参数用逗号隔开 字符串支持模版占位符, 支持\n 和 \t
 */

/**
 * @author huanmin
 * @date 2024/11/22
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class EchoSyntaxNode extends LineSyntaxNode {
    public EchoSyntaxNode() {
        super(SyntaxNodeType.ECHO_EXP);
    }
    
    public EchoSyntaxNode(SyntaxNodeType type) {
        super(type);
    }
    
    @Override
    protected TokenType getTargetTokenType() {
        return TokenType.ECHO;
    }

    @Override
    public boolean buildStatement(List<Token> tokens,List<SyntaxNode> syntaxNodeList) {
        //优化：缓存size，避免在循环中重复调用
        int tokensSize = tokens.size();
        // 遍历标记序列
        for (int i = 0; i < tokensSize; i++) {
            Token token = tokens.get(i);
            if (token.type == TokenType.ECHO) {
                //记录结束下标, 用于截取和删除
                int endIndex = SyntaxNodeUtil.findLineEndIndex(tokens, i);
                //截取ECHO语句的标记序列 不包含ECHO
                List<Token> newToken = new ArrayList<>(tokens.subList(i + 1, endIndex));
                //去掉注释
                SyntaxNodeUtil.removeComments(newToken);
                EchoSyntaxNode exportExpNode = new EchoSyntaxNode(SyntaxNodeType.ECHO_EXP);
                exportExpNode.setValue(newToken);
                //设置行号
                exportExpNode.setLine(token.getLine());
                syntaxNodeList.add(exportExpNode);
                //删除已经解析的标记
                tokens.subList(i, endIndex).clear();
                return true;
            }

        }
        return false;
    }


    @Override
    public void run(NfContext context, SyntaxNode syntaxNode) {
        List<Token> tokens = syntaxNode.getValue();
        if (tokens == null) {
            // echo语句允许tokens为空（空打印）
            tokens = new ArrayList<>();
        }
        NfContextScope mainScope = context.getMainScope();
        //获取全局中是否存在log
        NfVariableInfo variable = mainScope.getVariable("log");
        StringBuilder prints = toPrint(tokens, context, syntaxNode);
        if (variable != null) {
            Object log = variable.getValue();
            //转化log对象
            if (log instanceof Logger) {
                Logger logger = (Logger) log;
                logger.info(prints.toString());
            } else {
                System.out.println(prints);
            }
        } else {
            System.out.println(prints);
        }


    }


    private  StringBuilder toPrint(List<Token> tokens,NfContext context,SyntaxNode syntaxNode){
        StringBuilder sb = new StringBuilder(NullConstants.STRING_BUILDER_INITIAL_CAPACITY);
        StringBuilder exp= new StringBuilder(NullConstants.STRING_BUILDER_INITIAL_CAPACITY);
        //目前打印只支持字符串和变量和常亮
        for (Token token : tokens) {
            switch (token.type){
                case LINE_END_SYMBOL:
                    sb.append("\n");
                    break;
                case TAB_SYMBOL:
                    sb.append("\t");
                    break;
                case STRING:
                    // 普通引号字符串通过当前表达式惰性求值，保持与同级调用的源码顺序
                    String literal = unwrapStringToken(token.value);
                    String value = containsTemplateBraces(literal)
                        ? NfCalculator.LITERAL_INTERPOLATOR_NAME + ".interpolate("
                            + toJexlStringLiteral(literal) + ")"
                        : toJexlStringLiteral(literal);
                    exp.append(value);
                    break;
                case TEMPLATE_STRING:
                    // 处理模板字符串，去除首尾的 ```，然后替换占位符
                    // 模板字符串应该直接输出，不通过表达式计算
                    String templateValue = token.value;
                    // 去除首尾的 ```
                    if (templateValue.startsWith("```") && templateValue.endsWith("```")) {
                        templateValue = templateValue.substring(3, templateValue.length() - 3);
                    }
                    // 替换占位符
                    if (templateValue.contains("{") && templateValue.contains("}")) {
                        templateValue = replaceTemplate(templateValue, context);
                    }
                    // 如果 exp 中有内容，先计算并输出
                    if (exp.length() > 0) {
                        try {
                            Object arithmetic = NfCalculator.arithmetic(exp.toString(), context);
                            sb.append(arithmetic);
                            exp = new StringBuilder(NullConstants.STRING_BUILDER_INITIAL_CAPACITY);
                        } catch (Exception e) {
                            throw new NfException(e, "Line:{}, 表达式计算错误: {} , syntax: {}", syntaxNode.getLine(), exp, syntaxNode);
                        }
                    }
                    // 直接输出模板字符串内容
                    sb.append(templateValue);
                    break;
                case COMMA:
                    if (exp.length()==0){
                        break;
                    }
                    try {
                        Object arithmetic = NfCalculator.arithmetic(exp.toString(), context);
                        exp = new StringBuilder(NullConstants.STRING_BUILDER_INITIAL_CAPACITY);
                        sb.append(arithmetic);
                    } catch (Exception e) {
                        throw new NfException(e, "Line:{}, 表达式计算错误: {} , syntax: {}", syntaxNode.getLine(), exp, syntaxNode);
                    }
                    break;
                default:
                    exp.append(token.value);
                    break;
            }
        }
        if (exp.length() > 0) {
            try {
                Object arithmetic = NfCalculator.arithmetic(exp.toString(), context);
                sb.append(arithmetic);
            } catch (Exception e) {
                throw new NfException(e, "Line:{}, 表达式计算错误: {} , syntax: {}", syntaxNode.getLine(), exp, syntaxNode);
            }
        }
        return sb;
    }


    /**
     * 求值表达式 token。普通引号字面量和反引号模板都在源码字面量层处理一次，
     * 其他表达式交给 NfCalculator；不会对求值结果再次插值。
     */
    public static Object evaluateExpression(List<Token> tokens, NfContext context) {
        if (tokens == null || tokens.isEmpty()) {
            return null;
        }
        if (tokens.size() == 1) {
            Token token = tokens.get(0);
            if (token.type == TokenType.STRING) {
                return replaceLiteralTemplate(unwrapStringToken(token.value), context);
            }
            if (token.type == TokenType.TEMPLATE_STRING) {
                return replaceTemplate(unwrapTemplateToken(token.value), context);
            }
        }
        return NfCalculator.arithmetic(prepareExpression(tokens, context), context);
    }

    /**
     * 将表达式中的源码字符串字面量处理为 JEXL 字符串字面量。
     * 普通引号字面量通过当前表达式中的惰性插值器求值，保证占位符和同级调用
     * 仍按源码顺序执行；反引号模板沿用原规则。
     */
    public static String prepareExpression(List<Token> tokens, NfContext context) {
        if (tokens == null || tokens.isEmpty()) {
            return "";
        }
        List<Token> renderedTokens = new ArrayList<>(tokens.size());
        for (Token token : tokens) {
            if (token.type == TokenType.STRING) {
                String literal = unwrapStringToken(token.value);
                String rendered = containsTemplateBraces(literal)
                    ? NfCalculator.LITERAL_INTERPOLATOR_NAME + ".interpolate("
                        + toJexlStringLiteral(literal) + ")"
                    : toJexlStringLiteral(literal);
                renderedTokens.add(new Token(TokenType.STRING, rendered, token.line));
            } else if (token.type == TokenType.TEMPLATE_STRING) {
                String rendered = replaceTemplate(unwrapTemplateToken(token.value), context);
                renderedTokens.add(new Token(TokenType.TEMPLATE_STRING, toJexlStringLiteral(rendered), token.line));
            } else {
                renderedTokens.add(token);
            }
        }
        return TokenUtil.mergeToken(renderedTokens).toString();
    }

    private static boolean containsTemplateBraces(String literal) {
        return literal != null && (literal.indexOf('{') >= 0 || literal.indexOf('}') >= 0);
    }

    /**
     * 普通单/双引号字符串的插值规则：
     * 单花括号插值一次，双花括号表示字面花括号；插入值不再递归处理。
     */
    public static String replaceLiteralTemplate(String str, NfContext context) {
        if (str == null || str.isEmpty()) {
            return str;
        }
        StringBuilder result = new StringBuilder(str.length());
        Map<String, String> evaluated = new HashMap<>();
        int i = 0;
        while (i < str.length()) {
            char current = str.charAt(i);
            if (current == '{') {
                if (i + 1 < str.length() && str.charAt(i + 1) == '{') {
                    result.append('{');
                    i += 2;
                    continue;
                }
                int end = str.indexOf('}', i + 1);
                if (end < 0) {
                    result.append(current);
                    i++;
                    continue;
                }
                String expression = str.substring(i + 1, end).trim();
                String value = evaluated.get(expression);
                if (value == null) {
                    // 先按变量读取，避免 div 等 JEXL 运算符别名作为单个变量时被当成表达式
                    NfVariableInfo variable = context.getVariable(expression);
                    Object interpolationValue;
                    if (variable != null) {
                        interpolationValue = variable.getValue();
                    } else {
                        interpolationValue = NfCalculator.arithmetic(expression, context);
                    }
                    value = interpolationValue == null ? "" : String.valueOf(interpolationValue);
                    evaluated.put(expression, value);
                }
                result.append(value);
                i = end + 1;
                continue;
            }
            if (current == '}' && i + 1 < str.length() && str.charAt(i + 1) == '}') {
                result.append('}');
                i += 2;
                continue;
            }
            result.append(current);
            i++;
        }
        return result.toString();
    }

    public static String unwrapStringToken(String tokenValue) {
        if (tokenValue == null || tokenValue.length() < 2) {
            return tokenValue;
        }
        char first = tokenValue.charAt(0);
        char last = tokenValue.charAt(tokenValue.length() - 1);
        if ((first == '"' || first == '\'') && first == last) {
            return tokenValue.substring(1, tokenValue.length() - 1);
        }
        return tokenValue;
    }

    public static String unwrapTemplateToken(String tokenValue) {
        if (tokenValue != null && tokenValue.startsWith("```") && tokenValue.endsWith("```")
            && tokenValue.length() >= 6) {
            return tokenValue.substring(3, tokenValue.length() - 3);
        }
        return tokenValue;
    }

    public static String toJexlStringLiteral(String value) {
        if (value == null) {
            return "\"\"";
        }
        StringBuilder escaped = new StringBuilder(value.length() + 8);
        escaped.append('"');
        for (int i = 0; i < value.length(); i++) {
            char current = value.charAt(i);
            switch (current) {
                case '\\':
                    escaped.append("\\\\");
                    break;
                case '"':
                    escaped.append("\\\"");
                    break;
                case '\n':
                    escaped.append("\\n");
                    break;
                case '\r':
                    escaped.append("\\r");
                    break;
                case '\t':
                    escaped.append("\\t");
                    break;
                default:
                    escaped.append(current);
            }
        }
        escaped.append('"');
        return escaped.toString();
    }

    /**
     * 传入一个字符串"123:{c} {b}"  将全部的模版替换为实际的值
     * 公共静态方法，供其他语法节点复用
     * 
     * @param str 包含占位符的字符串
     * @param context NF上下文
     * @return 替换后的字符串
     */
    public static String replaceTemplate(String str, NfContext context) {
        //找到所有的模版占位符
        int start = str.indexOf("{");
        int end = str.indexOf("}");
        while (start != -1 && end != -1) {
            //取出模版占位符
            String template = str.substring(start, end + 1);
            //取出变量名
            String varName = template.substring(1, template.length() - 1);
            //取出变量的值
            NfVariableInfo variable = context.getVariable(varName);
            //如果没有可能是表达式,利用计算器计算
            if (variable == null) {
                Object arithmetic = NfCalculator.arithmetic(varName, context);
                variable = new NfVariableInfo();
                variable.setValue(arithmetic);
            }
            Object value1 = variable.getValue()==null?"":variable.getValue();
            //(对象打印导致的)如果内容中有{和} 需要替换为其他字符,否则会被当做模版占位符, 替换为中文的括号
            if (value1.toString().contains("{") && value1.toString().contains("}")) {
                value1 = value1.toString().replace("{", "【").replace("}", "】");
            }
            //替换模版占位符
            str = str.replace(template, value1.toString());
            //继续找下一个模版占位符
            start = str.indexOf("{");
            end = str.indexOf("}");
        }
        return str;
    }




    @Override
    public String toString() {
        return  "echo "+ TokenUtil.mergeToken(getValue());
    }
}
