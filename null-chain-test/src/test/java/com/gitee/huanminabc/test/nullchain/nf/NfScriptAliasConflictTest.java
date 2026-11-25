package com.gitee.huanminabc.test.nullchain.nf;

import com.gitee.huanminabc.nullchain.language.NfException;
import com.gitee.huanminabc.nullchain.language.NfMain;
import com.gitee.huanminabc.nullchain.language.NfScriptRegistry;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * B5-9：不同脚本占用同一别名时报告冲突，同一脚本重复导入保持幂等。
 */
@Slf4j
public class NfScriptAliasConflictTest {

    private final List<String> registered = new ArrayList<>();
    private String scriptA;
    private String scriptB;

    @BeforeEach
    public void setUp() {
        NfAliasProbe.reset();
        String suffix = String.valueOf(System.nanoTime());
        scriptA = "aliasA_" + suffix;
        scriptB = "aliasB_" + suffix;
        register(scriptA, "Integer value = 11");
        register(scriptB, "Integer value = 22");
    }

    @AfterEach
    public void tearDown() {
        for (String name : registered) {
            NfScriptRegistry.removeScript(name);
        }
        NfAliasProbe.reset();
    }

    @Test
    public void differentScriptsWithSameAliasShouldFailClearly() {
        String script = "import nf " + scriptA + " as x\n" +
                "import nf " + scriptB + " as x\n";

        NfException error = assertThrows(NfException.class, () -> NfMain.run(script, log, null));
        assertTrue(error.getMessage().contains("别名 'x'"), error.getMessage());
        assertTrue(error.getMessage().contains(scriptA), error.getMessage());
        assertTrue(error.getMessage().contains(scriptB), error.getMessage());
    }

    @Test
    public void sameScriptRepeatedWithSameAliasShouldStayIdempotent() {
        String script = "import nf " + scriptA + " as x\n" +
                "import nf " + scriptA + " as x\n" +
                "Integer result = x.value\n" +
                "export result\n";

        assertEquals(11, NfMain.run(script, log, null));
    }

    @Test
    public void differentAliasesShouldReadTheirOwnValues() {
        String script = "import nf " + scriptA + " as x\n" +
                "import nf " + scriptB + " as y\n" +
                "Integer result = x.value + y.value\n" +
                "export result\n";

        assertEquals(33, NfMain.run(script, log, null));
    }

    @Test
    public void repeatedImportShouldExecuteImportedScriptOnlyOnce() {
        String countedScript = "aliasCounted_" + System.nanoTime();
        register(countedScript, "import type com.gitee.huanminabc.test.nullchain.nf.NfAliasProbe\n" +
                "Integer value = NfAliasProbe.increment()\n");

        String script = "import nf " + countedScript + " as x\n" +
                "import nf " + countedScript + " as x\n" +
                "Integer result = x.value\n" +
                "export result\n";

        assertEquals(1, NfMain.run(script, log, null));
        assertEquals(1, NfAliasProbe.count(), "重复导入不应再次执行被导入脚本");
    }

    @Test
    public void laterAccessToConflictAliasShouldNotChangeOriginalBinding() {
        String script = "import nf " + scriptA + " as x\n" +
                "Integer first = x.value\n" +
                "import nf " + scriptB + " as x\n";

        NfException error = assertThrows(NfException.class, () -> NfMain.run(script, log, null));
        assertTrue(error.getMessage().contains("已绑定脚本"), error.getMessage());
    }

    private void register(String name, String content) {
        NfScriptRegistry.registerScript(name, content);
        registered.add(name);
    }
}
