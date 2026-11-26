package com.gitee.huanminabc.test.nullchain.nf;

import com.gitee.huanminabc.nullchain.language.NfSynta;
import com.gitee.huanminabc.nullchain.language.NfToken;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 仓库内 NF 资源的整体解析兼容性。
 *
 * <p>工具包无法枚举仓库外调用方的脚本；这里覆盖仓库自带的非预期错误资源，
 * 防止语义收紧后出现未被单点用例引用的资源解析回归。</p>
 */
public class NfResourceCompatibilityTest {

    @Test
    @DisplayName("仓库内所有非预期错误的 .nf 资源保持可解析")
    public void testRepositoryNfResourcesStillParse() throws Exception {
        URL resource = getClass().getClassLoader().getResource("nf");
        assertNotNull(resource, "找不到 nf 资源根目录");
        Path root = Paths.get(resource.toURI());

        List<String> parsed = new ArrayList<>();
        List<String> failures = new ArrayList<>();
        try (Stream<Path> stream = Files.walk(root)) {
            List<Path> files = stream.filter(Files::isRegularFile)
                .filter(path -> path.toString().endsWith(".nf"))
                .sorted()
                .collect(Collectors.toList());
            for (Path path : files) {
                String relative = root.relativize(path).toString()
                    .replace(File.separatorChar, '/');
                if (isExpectedErrorResource(relative)) {
                    continue;
                }
                String script = new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
                try {
                    NfSynta.buildMainStatement(NfToken.tokens(script));
                    parsed.add(relative);
                } catch (Exception e) {
                    failures.add(relative + " -> " + e.getMessage());
                }
            }
        }

        assertTrue(failures.isEmpty(), failures.toString());
        assertTrue(parsed.size() >= 90, "实际解析资源数: " + parsed.size());
    }

    /**
     * 这些资源专门用于断言错误路径，不能按“应当成功解析”处理。
     */
    private boolean isExpectedErrorResource(String relative) {
        String lower = relative.toLowerCase(Locale.ROOT);
        if (lower.contains("error")) {
            return true;
        }
        if (lower.equals("keyword/keyword_function_test.nf")
            || lower.equals("keyword/keyword_param_simple.nf")) {
            return true;
        }
        if ("scope/scope_function_global_duplicate.nf".equals(lower)) {
            return false;
        }
        return lower.startsWith("scope/") && lower.contains("duplicate");
    }
}
