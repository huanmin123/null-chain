package com.gitee.huanminabc.test.nullchain.nf.expression;

import com.gitee.huanminabc.nullchain.language.NfRun;
import com.gitee.huanminabc.nullchain.language.NfSynta;
import com.gitee.huanminabc.nullchain.language.NfToken;
import com.gitee.huanminabc.nullchain.language.internal.NfContext;
import com.gitee.huanminabc.nullchain.language.syntaxNode.SyntaxNode;
import com.gitee.huanminabc.nullchain.language.token.Token;
import com.gitee.huanminabc.test.nullchain.task.RequiredParamTask;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * B4-3：NF run 复用 NullType 校验，缺必填不进入 init/run，可选参数使用默认值。
 */
public class RequiredParamValidationTest {

    @Test
    public void nfRunShouldRejectMissingRequiredBeforeInitOrRun() {
        RequiredParamTask.reset();

        assertThrows(RuntimeException.class, () -> runScript(
                "import task com.gitee.huanminabc.test.nullchain.task.RequiredParamTask as req\n" +
                        "run req()\n" +
                        "export \"done\"\n"));

        assertEquals(0, RequiredParamTask.INIT_COUNT.get());
        assertEquals(0, RequiredParamTask.RUN_COUNT.get());
    }

    @Test
    public void nfRunShouldApplyOptionalDefault() {
        RequiredParamTask.reset();

        Object result = runScript(
                "import task com.gitee.huanminabc.test.nullchain.task.RequiredParamTask as req\n" +
                        "run req(\"value\")\n" +
                        "export \"done\"\n");

        assertEquals("done", result);
        assertEquals(1, RequiredParamTask.INIT_COUNT.get());
        assertEquals(1, RequiredParamTask.RUN_COUNT.get());
    }

    private Object runScript(String script) {
        List<Token> tokens = NfToken.tokens(script);
        List<SyntaxNode> syntaxNodes = NfSynta.buildMainStatement(tokens);
        return NfRun.run(syntaxNodes, new NfContext(), null, null);
    }
}
