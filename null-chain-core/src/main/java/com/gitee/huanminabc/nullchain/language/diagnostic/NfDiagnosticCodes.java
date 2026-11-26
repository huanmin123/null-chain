package com.gitee.huanminabc.nullchain.language.diagnostic;

/**
 * NF 稳定诊断错误码。
 *
 * <p>错误码一旦发布用于工具消费，不应随文案调整而改变。
 * 新增检查使用新的错误码，不复用旧码表达不同语义。</p>
 */
public final class NfDiagnosticCodes {

    private NfDiagnosticCodes() {
    }

    /** 语法解析错误。 */
    public static final String SYNTAX_ERROR = "NF1001";
    /** 控制流位置错误（break/continue/return）。 */
    public static final String CONTROL_FLOW = "NF1002";
    /** 变量重复声明。 */
    public static final String DUPLICATE_VARIABLE = "NF1003";
    /** 函数重复定义。 */
    public static final String DUPLICATE_FUNCTION = "NF1004";
    /** 函数定义位置错误。 */
    public static final String FUNCTION_DEFINITION_POSITION = "NF1005";

    /** 未定义变量（warning）。 */
    public static final String UNDEFINED_VARIABLE = "NF1101";
    /** 本地函数调用参数个数不匹配（warning）。 */
    public static final String FUNCTION_ARITY_MISMATCH = "NF1102";
    /** 不可达语句（warning）。 */
    public static final String UNREACHABLE_CODE = "NF1103";
    /** 未使用的局部变量（warning）。 */
    public static final String UNUSED_VARIABLE = "NF1104";
    /** 未定义函数（warning）。 */
    public static final String UNDEFINED_FUNCTION = "NF1105";

    /** 静态分析器自身失败（warning，不阻断执行）。 */
    public static final String STATIC_ANALYSIS_FAILED = "NF9000";
}
