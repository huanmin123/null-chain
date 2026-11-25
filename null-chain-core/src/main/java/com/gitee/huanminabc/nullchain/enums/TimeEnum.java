package com.gitee.huanminabc.nullchain.enums;

import java.math.BigInteger;

/**
 * 时间单位及换算。
 *
 * <p>无锚点换算采用 JDK {@link java.time.temporal.ChronoUnit} 的 Gregorian 平均时长：
 * 月 {@value #C8} 毫秒、年 {@value #C9} 毫秒，周 7 日、日 24 小时，12 月等于 1 年。
 * 换算按精确比例计算后向零截断一次；结果超出 {@code long} 范围时饱和到
 * {@link Long#MIN_VALUE} 或 {@link Long#MAX_VALUE}。</p>
 */
public enum TimeEnum {

    /**
     * 毫秒
     */
    MILLISECONDS,

    /**
     * 秒
     */
    SECONDS,

    /**
     * 分钟
     */
    MINUTES,

    /**
     * 小时
     */
    HOURS,

    /**
     * 天
     */
    DAYS,

    /**
     * 周
     */
    WEEKS,

    /**
     * 月（Gregorian 平均时长）
     */
    MONTHS,

    /**
     * 年（Gregorian 平均时长）
     */
    YEARS;


    // Handy constants for conversion methods（全部以毫秒为基准）
    static final long C0 = 1L;
    static final long C1 = 1000L;
    static final long C2 = 1L; //毫秒
    static final long C3 = 1000L; //秒
    static final long C4 = 60L * 1000L; //分钟
    static final long C5 = 60L * C4; //小时
    static final long C6 = 24L * C5; //天

    //获取星期的天数
    static final long C7 = 7L * C6;

    // ChronoUnit.MONTHS / YEARS 的 Gregorian 平均时长（毫秒）
    static final long C8 = 2629746000L;

    static final long C9 = 31556952000L;

    static final long MAX = Long.MAX_VALUE;

    private static final BigInteger MAX_VALUE = BigInteger.valueOf(Long.MAX_VALUE);
    private static final BigInteger MIN_VALUE = BigInteger.valueOf(Long.MIN_VALUE);

    /**
     * 返回该单位对应的毫秒数。
     *
     * @return 单位毫秒数
     */
    long unitMillis() {
        switch (this) {
            case MILLISECONDS:
                return C2;
            case SECONDS:
                return C3;
            case MINUTES:
                return C4;
            case HOURS:
                return C5;
            case DAYS:
                return C6;
            case WEEKS:
                return C7;
            case MONTHS:
                return C8;
            case YEARS:
                return C9;
            default:
                throw new AssertionError("未支持的时间单位: " + this);
        }
    }

    /**
     * 按精确比例换算并只向零截断一次，溢出饱和。
     *
     * @param d            源单位数量
     * @param sourceMillis 源单位毫秒数
     * @param targetMillis 目标单位毫秒数
     * @return 目标单位数量
     */
    static long convertAmount(long d, long sourceMillis, long targetMillis) {
        if (d == 0L) {
            return 0L;
        }
        BigInteger result = BigInteger.valueOf(d)
                .multiply(BigInteger.valueOf(sourceMillis))
                .divide(BigInteger.valueOf(targetMillis));
        if (result.compareTo(MAX_VALUE) > 0) {
            return Long.MAX_VALUE;
        }
        if (result.compareTo(MIN_VALUE) < 0) {
            return Long.MIN_VALUE;
        }
        return result.longValue();
    }

    /**
     * Converts the given time duration in the given unit to this unit.
     * Conversions from finer to coarser granularities truncate, so
     * lose precision. For example, converting {@code 999} milliseconds
     * to seconds results in {@code 0}. Conversions from coarser to
     * finer granularities with arguments that would numerically
     * overflow saturate to {@code Long.MIN_VALUE} if negative or
     * {@code Long.MAX_VALUE} if positive.
     *
     * <p>For example, to convert 10 minutes to milliseconds, use:
     * {@code TimeEnum.MILLISECONDS.convert(10L, TimeEnum.MINUTES)}
     *
     * @param sourceDuration the time duration in the given {@code sourceUnit}
     * @param sourceUnit     the unit of the {@code sourceDuration} argument
     * @return the converted duration in this unit,
     * or {@code Long.MIN_VALUE} if conversion would negatively
     * overflow, or {@code Long.MAX_VALUE} if it would positively overflow.
     */
    public long convert(long sourceDuration, TimeEnum sourceUnit) {
        if (sourceUnit == null) {
            throw new NullPointerException("sourceUnit");
        }
        return convertAmount(sourceDuration, sourceUnit.unitMillis(), unitMillis());
    }

    /**
     * Equivalent to
     * {@link #convert(long, TimeEnum) MILLISECONDS.convert(duration, this)}.
     *
     * @param duration the duration
     * @return the converted duration,
     * or {@code Long.MIN_VALUE} if conversion would negatively
     * overflow, or {@code Long.MAX_VALUE} if it would positively overflow.
     */
    public long toMillis(long duration) {
        return convertAmount(duration, unitMillis(), C2);
    }

    /**
     * Equivalent to
     * {@link #convert(long, TimeEnum) SECONDS.convert(duration, this)}.
     *
     * @param duration the duration
     * @return the converted duration,
     * or {@code Long.MIN_VALUE} if conversion would negatively
     * overflow, or {@code Long.MAX_VALUE} if it would positively overflow.
     */
    public long toSeconds(long duration) {
        return convertAmount(duration, unitMillis(), C3);
    }

    /**
     * Equivalent to
     * {@link #convert(long, TimeEnum) MINUTES.convert(duration, this)}.
     *
     * @param duration the duration
     * @return the converted duration,
     * or {@code Long.MIN_VALUE} if conversion would negatively
     * overflow, or {@code Long.MAX_VALUE} if it would positively overflow.
     */
    public long toMinutes(long duration) {
        return convertAmount(duration, unitMillis(), C4);
    }

    /**
     * Equivalent to
     * {@link #convert(long, TimeEnum) HOURS.convert(duration, this)}.
     *
     * @param duration the duration
     * @return the converted duration,
     * or {@code Long.MIN_VALUE} if conversion would negatively
     * overflow, or {@code Long.MAX_VALUE} if it would positively overflow.
     */
    public long toHours(long duration) {
        return convertAmount(duration, unitMillis(), C5);
    }

    /**
     * Equivalent to
     * {@link #convert(long, TimeEnum) DAYS.convert(duration, this)}.
     *
     * @param duration the duration
     * @return the converted duration
     */
    public long toDays(long duration) {
        return convertAmount(duration, unitMillis(), C6);
    }

    /**
     * 转换为周。
     *
     * @param duration 当前单位数量
     * @return 周数量，溢出时饱和
     */
    public long toWeeks(long duration) {
        return convertAmount(duration, unitMillis(), C7);
    }

    /**
     * 转换为月。
     *
     * @param duration 当前单位数量
     * @return 月数量，溢出时饱和
     */
    public long toMonths(long duration) {
        return convertAmount(duration, unitMillis(), C8);
    }

    /**
     * 转换为年。
     *
     * @param duration 当前单位数量
     * @return 年数量，溢出时饱和
     */
    public long toYears(long duration) {
        return convertAmount(duration, unitMillis(), C9);
    }
}
