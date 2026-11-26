package com.gitee.huanminabc.nullchain.language;

/**
 * 循环退出异常
 *
 * <p>当执行break语句时抛出此异常，用于立即停止当前分支并退出最近的合法循环。
 * 该异常由循环节点消费，不应穿透函数或Lambda边界。</p>
 *
 * @author huanmin
 * @date 2026/11/25
 */
public class NfBreakException extends NfException {

    private static final long serialVersionUID = 1L;

    /**
     * 构造函数
     *
     * @param line 行号
     */
    public NfBreakException(int line) {
        super("Line:{} ,Break from loop", line);
    }
}
