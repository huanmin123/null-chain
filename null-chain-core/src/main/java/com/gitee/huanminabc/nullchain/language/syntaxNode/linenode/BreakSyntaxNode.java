package com.gitee.huanminabc.nullchain.language.syntaxNode.linenode;

import com.gitee.huanminabc.nullchain.language.NfBreakException;
import com.gitee.huanminabc.nullchain.language.NfException;
import com.gitee.huanminabc.nullchain.language.NfSynta;
import com.gitee.huanminabc.nullchain.language.NfSyntaxException;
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
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
@EqualsAndHashCode(callSuper = true)
@Data
@ToString(callSuper = true)
public class BreakSyntaxNode extends LineSyntaxNode {
    public BreakSyntaxNode() {
        super(SyntaxNodeType.BREAK_EXP);
    }
    
    public BreakSyntaxNode(SyntaxNodeType type) {
        super(type);
    }
    
    @Override
    protected TokenType getTargetTokenType() {
        return TokenType.BREAK;
    }

    @Override
    public boolean buildStatement(List<Token> tokens, List<SyntaxNode> syntaxNodeList) {
        Token token = tokens.get(0);

        // 解析期检查 break 的最近控制边界，函数/Lambda 边界会截断查找
        ParseScopeTracker tracker = NfSynta.getCurrentTracker();
        if (tracker != null) {
            ParseScopeTracker.BreakContext breakContext = tracker.resolveBreakContext();
            if (breakContext == ParseScopeTracker.BreakContext.SWITCH) {
                throw new NfSyntaxException(
                    token.getLine(),
                    "switch控制流错误",
                    "switch 不需要 break，case 执行完会自动结束",
                    token.getValue(),
                    "请删除该 break；如需退出 case 内自有循环，请把 break 放进该循环"
                );
            }
            if (breakContext == ParseScopeTracker.BreakContext.NONE) {
                throw new NfSyntaxException(
                    token.getLine(),
                    "控制流错误",
                    "break 语句只能在循环中使用",
                    token.getValue(),
                    "请将 break 放在 for、while 或 do-while 循环内部"
                );
            }
        }

        List<Token> newToken = new ArrayList<>(Collections.singletonList(token));
        int removeCount = 1;
        while (removeCount < tokens.size() && tokens.get(removeCount).type == TokenType.COMMENT) {
            removeCount++;
        }
        SyntaxNodeUtil.clearLeadingTokens(tokens, removeCount);
        BreakSyntaxNode breakSyntaxNode = new BreakSyntaxNode(SyntaxNodeType.BREAK_EXP);
        breakSyntaxNode.setValue(newToken);
        breakSyntaxNode.setLine(token.getLine());
        syntaxNodeList.add(breakSyntaxNode);
        return true;
    }


    @Override
    public void run(NfContext context, SyntaxNode syntaxNode) {
        // 从当前作用域向上查找最近的合法循环；函数/Lambda 和 switch 边界不能被穿透
        String scopeId = context.getCurrentScopeId();
        while (scopeId != null) {
            NfContextScope scope = context.getScope(scopeId);
            if (scope == null) {
                break;
            }
            if (scope.getType() == NfContextScopeType.FOR) {
                throw new NfBreakException(syntaxNode.getLine());
            }
            if (scope.getType() == NfContextScopeType.SWITCH) {
                throw new NfException("Line:{} ,switch 不需要 break，case 执行完会自动结束", syntaxNode.getLine());
            }
            if (scope.getType() == NfContextScopeType.ALL) {
                break;
            }
            scopeId = scope.getParentScopeId();
        }
        throw new NfException("Line:{} ,break语句必须在for循环内使用", syntaxNode.getLine());
    }
}
