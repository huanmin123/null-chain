package com.gitee.huanminabc.nullchain.common;

import com.gitee.huanminabc.nullchain.enums.DateFormatEnum;
import com.gitee.huanminabc.nullchain.enums.DateOffsetEnum;
import com.gitee.huanminabc.nullchain.enums.TimeEnum;
import com.gitee.huanminabc.nullchain.language.NfException;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.TimeZone;

/**
 * Null日期格式化工具类 - 提供日期格式化的工具功能
 *
 * <p>该类提供了日期格式化的工具功能，支持Date、LocalDate、LocalDateTime、LocalTime、
 * ZonedDateTime、10或13位时间戳(数值或字符串)等格式。系统默认时区在每次公开调用入口
 * 捕获一次，并在该次计算内部统一传递，不在类加载时缓存。</p>
 *
 * <h3>主要功能：</h3>
 * <ul>
 *   <li>日期格式化：格式化各种日期类型</li>
 *   <li>时间戳处理：处理10位和13位时间戳</li>
 *   <li>类型转换：在不同日期类型间转换</li>
 *   <li>格式验证：验证日期格式的正确性</li>
 *   <li>时区处理：处理时区相关的日期操作</li>
 * </ul>
 *
 * <h3>设计特点：</h3>
 * <ul>
 *   <li>多格式支持：支持多种日期格式</li>
 *   <li>类型安全：通过类型检查保证安全性</li>
 *   <li>异常处理：完善的异常处理机制</li>
 *   <li>性能优化：提供高效的日期处理</li>
 * </ul>
 *
 * @author huanmin
 * @version 1.1.1
 * @see Date 日期类
 * @see LocalDate 本地日期类
 * @see LocalDateTime 本地日期时间类
 * @see DateFormatEnum 日期格式枚举
 * @see DateOffsetEnum 日期偏移枚举
 * @see TimeEnum 时间枚举
 * @since 1.0.0
 */
public class NullDateFormat {

    /**
     * 将时间类型(Date,LocalDate,LocalDateTime), 10或13位时间戳(数值或字符串) ,进行时间偏移。
     *
     * <p>月、年、周、日按本地日历计算；小时及以下按固定时长计算。Date、时间戳和含偏移
     * 格式的字符串保留真实瞬时。默认时区在本次调用入口捕获。</p>
     *
     * @param controlEnum 偏移方向（加、减、开始、结束等）
     * @param num         偏移量
     * @param timeEnum    时间单位
     */
    public static <T> T dateOffset(T date, DateOffsetEnum controlEnum, int num, TimeEnum timeEnum) throws ParseException {
        if (date == null) {
            return null;
        }
        if (controlEnum == null || timeEnum == null) {
            return null;
        }
        ZoneId zone = ZoneId.systemDefault();
        ParsedDate input = parseDateValue(date, zone);
        if (input == null || input.kind == DateKind.LOCAL_TIME) {
            return null;
        }

        long epochMilli = offsetEpoch(input, controlEnum, num, timeEnum, zone);
        return fromEpoch(epochMilli, date.getClass(), date, input, zone);
    }

    /**
     * 将日期对象格式化为指定格式的字符串。
     *
     * @param value 日期对象
     * @param dateFormatEnum 日期格式枚举
     * @return 格式化后的日期字符串
     */
    public static <T> String toString(T value, DateFormatEnum dateFormatEnum) {
        if (value == null || dateFormatEnum == null) {
            return null;
        }
        ZoneId zone = ZoneId.systemDefault();
        ParsedDate parsed = parseDateValue(value, zone);
        if (parsed == null || parsed.kind == DateKind.LOCAL_TIME) {
            return null;
        }
        long epochMilli = parsed.kind == DateKind.INSTANT
                ? parsed.instant.toEpochMilli()
                : parsed.dateTime.atZone(zone).toInstant().toEpochMilli();
        try {
            return formatDate(epochMilli, dateFormatEnum, zone);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * @param date1 第一个日期
     * @param date2 第二个日期
     * @return -1 date1&lt;date2 0 date1=date2 1 date1&gt;date2 ,null 无法比较
     */
    public static Integer dateCompare(Object date1, Object date2) {
        ZoneId zone = ZoneId.systemDefault();
        ParsedDate parsed1 = parseDateValue(date1, zone);
        ParsedDate parsed2 = parseDateValue(date2, zone);
        Long time1 = toEpochOrNull(parsed1, zone);
        Long time2 = toEpochOrNull(parsed2, zone);
        if (time1 == null || time2 == null) {
            return null;
        }
        return Long.compare(time1, time2);
    }

    /**
     * 计算两个日期之间的间隔。
     *
     * <p>结果为绝对完整单位。含瞬时的一端按以下规则处理：日和周按实际 24 小时和 168 小时，
     * 年和月在同一捕获系统区按完整日历单位计算；本地输入使用该区解析。纯 LocalDate 按日历，
     * LocalDateTime 无区按本地墙钟，同型 LocalTime 仅支持时间单位。</p>
     *
     * @param date1 第一个日期
     * @param date2 第二个日期
     * @param timeEnum 时间单位（年、月、日、时、分、秒等）
     * @return 两个日期之间的间隔数（绝对值），如果无法计算则返回 null
     */
    public static Long dateBetween(Object date1, Object date2, TimeEnum timeEnum) {
        if (date1 == null || date2 == null || timeEnum == null) {
            return null;
        }
        ZoneId zone = ZoneId.systemDefault();
        ParsedDate parsed1 = parseDateValue(date1, zone);
        ParsedDate parsed2 = parseDateValue(date2, zone);
        if (parsed1 == null || parsed2 == null) {
            return null;
        }
        try {
            return between(parsed1, parsed2, timeEnum, zone);
        } catch (Exception e) {
            return null;
        }
    }

    // ==================================================== 日期解析 ====================================================

    private enum DateKind {
        LOCAL_DATE,
        LOCAL_DATETIME,
        LOCAL_TIME,
        INSTANT
    }

    private static final class ParsedDate {
        private final DateKind kind;
        private final LocalDateTime dateTime;
        private final LocalTime time;
        private final Instant instant;
        private final DateFormatEnum format;
        private final int timestampDigits;

        private ParsedDate(DateKind kind, LocalDateTime dateTime, LocalTime time, Instant instant,
                           DateFormatEnum format, int timestampDigits) {
            this.kind = kind;
            this.dateTime = dateTime;
            this.time = time;
            this.instant = instant;
            this.format = format;
            this.timestampDigits = timestampDigits;
        }

        static ParsedDate localDate(LocalDate date, DateFormatEnum format) {
            return new ParsedDate(DateKind.LOCAL_DATE, date.atStartOfDay(), null, null, format, 0);
        }

        static ParsedDate localDateTime(LocalDateTime dateTime, DateFormatEnum format) {
            return new ParsedDate(DateKind.LOCAL_DATETIME, dateTime, null, null, format, 0);
        }

        static ParsedDate localTime(LocalTime time, DateFormatEnum format) {
            return new ParsedDate(DateKind.LOCAL_TIME, null, time, null, format, 0);
        }

        static ParsedDate instant(Instant instant, DateFormatEnum format, int timestampDigits) {
            return new ParsedDate(DateKind.INSTANT, null, null, instant, format, timestampDigits);
        }
    }

    /**
     * 解析日期输入并标记其时间语义。
     */
    private static ParsedDate parseDateValue(Object date, ZoneId zone) {
        if (date == null) {
            return null;
        }
        if (date instanceof Date) {
            return ParsedDate.instant(((Date) date).toInstant(), null, 0);
        }
        if (date instanceof Instant) {
            return ParsedDate.instant((Instant) date, null, 0);
        }
        if (date instanceof ZonedDateTime) {
            return ParsedDate.instant(((ZonedDateTime) date).toInstant(), null, 0);
        }
        if (date instanceof OffsetDateTime) {
            return ParsedDate.instant(((OffsetDateTime) date).toInstant(), null, 0);
        }
        if (date instanceof LocalDateTime) {
            return ParsedDate.localDateTime((LocalDateTime) date, null);
        }
        if (date instanceof LocalDate) {
            return ParsedDate.localDate((LocalDate) date, null);
        }
        if (date instanceof LocalTime) {
            return ParsedDate.localTime((LocalTime) date, null);
        }
        if (date instanceof Long || date instanceof Integer || date instanceof String) {
            return parseString(date.toString(), zone);
        }
        return null;
    }

    /**
     * 解析字符串输入。10、11、12、13 位纯数字沿用既有时间戳兼容规则。
     */
    private static ParsedDate parseString(String input, ZoneId zone) {
        ParsedDate timestamp = parseNumericTimestamp(input);
        if (timestamp != null) {
            return timestamp;
        }
        DateFormatEnum.ParsedDate parsed = DateFormatEnum.parseDateWithFormat(input);
        if (parsed == null) {
            return null;
        }
        DateFormatEnum format = parsed.getFormat();
        Date date = parsed.getDate();
        if (isInstantFormat(format)) {
            return ParsedDate.instant(date.toInstant(), format, 0);
        }
        LocalDateTime localDateTime = LocalDateTime.ofInstant(date.toInstant(), zone);
        if (isTimeOnlyFormat(format)) {
            return ParsedDate.localTime(localDateTime.toLocalTime(), format);
        }
        if (isDateOnlyFormat(format)) {
            return ParsedDate.localDate(localDateTime.toLocalDate(), format);
        }
        return ParsedDate.localDateTime(localDateTime, format);
    }

    /**
     * 10 秒或 13 位毫秒时间戳；11、12 位沿用“前 10 位加 000”的兼容解释。
     */
    private static ParsedDate parseNumericTimestamp(String input) {
        if (!DateFormatEnum.isPositiveNumeric(input)) {
            return null;
        }
        int length = input.length();
        if (length < 10 || length > 13) {
            return null;
        }
        String millis;
        int digits;
        if (length == 13) {
            millis = input;
            digits = 13;
        } else {
            millis = input.substring(0, 10) + "000";
            digits = length == 10 ? 10 : 0;
        }
        return ParsedDate.instant(Instant.ofEpochMilli(Long.parseLong(millis)), null, digits);
    }

    private static boolean isInstantFormat(DateFormatEnum format) {
        return format == DateFormatEnum.DATETIME_T_PATTERN;
    }

    private static boolean isDateOnlyFormat(DateFormatEnum format) {
        return format == DateFormatEnum.DATE_PATTERN
                || format == DateFormatEnum.MONTH_PATTERN
                || format == DateFormatEnum.NUM_DATE_PATTERN
                || format == DateFormatEnum.NUM_MONTH_PATTERN
                || format == DateFormatEnum.NUM_YEAR_PATTERN;
    }

    private static boolean isTimeOnlyFormat(DateFormatEnum format) {
        return format == DateFormatEnum.TIME_PATTERN
                || format == DateFormatEnum.TIME_MINUTE_PATTERN;
    }

    // ==================================================== 偏移计算 ====================================================

    private static long offsetEpoch(ParsedDate input, DateOffsetEnum controlEnum, int num,
                                    TimeEnum timeEnum, ZoneId zone) {
        boolean instantInput = input.kind == DateKind.INSTANT;
        LocalDateTime local = instantInput
                ? LocalDateTime.ofInstant(input.instant, zone)
                : input.dateTime;
        boolean fixedTimeUnit = isTimeUnit(timeEnum);

        switch (controlEnum) {
            case ADD:
                if (instantInput && fixedTimeUnit) {
                    return input.instant.toEpochMilli() + timeEnum.toMillis(num);
                }
                return toEpoch(addLocal(local, num, timeEnum), zone);
            case SUB:
                if (instantInput && fixedTimeUnit) {
                    return input.instant.toEpochMilli() - timeEnum.toMillis(num);
                }
                return toEpoch(addLocal(local, -(long) num, timeEnum), zone);
            case START:
                return toEpoch(startOfUnit(local, timeEnum), zone);
            case END:
                return toEpoch(endOfUnit(local, timeEnum), zone);
            case START_ADD:
                if (instantInput && fixedTimeUnit) {
                    return toEpoch(startOfUnit(local, timeEnum), zone) + timeEnum.toMillis(num);
                }
                return toEpoch(addLocal(startOfUnit(local, timeEnum), num, timeEnum), zone);
            case START_SUB:
                if (instantInput && fixedTimeUnit) {
                    return toEpoch(startOfUnit(local, timeEnum), zone) - timeEnum.toMillis(num);
                }
                return toEpoch(addLocal(startOfUnit(local, timeEnum), -(long) num, timeEnum), zone);
            case END_ADD:
                if (instantInput && fixedTimeUnit) {
                    return toEpoch(endOfUnit(local, timeEnum), zone) + timeEnum.toMillis(num);
                }
                return toEpoch(addLocal(endOfUnit(local, timeEnum), num, timeEnum), zone);
            case END_SUB:
                if (instantInput && fixedTimeUnit) {
                    return toEpoch(endOfUnit(local, timeEnum), zone) - timeEnum.toMillis(num);
                }
                return toEpoch(addLocal(endOfUnit(local, timeEnum), -(long) num, timeEnum), zone);
            default:
                throw new NfException(controlEnum + "不支持的时间控制类型");
        }
    }

    private static LocalDateTime addLocal(LocalDateTime dateTime, long amount, TimeEnum timeEnum) {
        switch (timeEnum) {
            case YEARS:
                return dateTime.plusYears(amount);
            case MONTHS:
                return dateTime.plusMonths(amount);
            case WEEKS:
                return dateTime.plusWeeks(amount);
            case DAYS:
                return dateTime.plusDays(amount);
            case HOURS:
                return dateTime.plusHours(amount);
            case MINUTES:
                return dateTime.plusMinutes(amount);
            case SECONDS:
                return dateTime.plusSeconds(amount);
            case MILLISECONDS:
                return dateTime.plusNanos(amount * 1_000_000L);
            default:
                throw new NfException(timeEnum + "不支持的时间单位");
        }
    }

    private static LocalDateTime startOfUnit(LocalDateTime dateTime, TimeEnum timeEnum) {
        switch (timeEnum) {
            case YEARS:
                return dateTime.withDayOfYear(1).with(LocalTime.MIN);
            case MONTHS:
                return dateTime.withDayOfMonth(1).with(LocalTime.MIN);
            case WEEKS:
                return dateTime.with(DayOfWeek.MONDAY).with(LocalTime.MIN);
            case DAYS:
                return dateTime.with(LocalTime.MIN);
            case HOURS:
                return dateTime.withMinute(0).withSecond(0).withNano(0);
            case MINUTES:
                return dateTime.withSecond(0).withNano(0);
            case SECONDS:
                return dateTime.withNano(0);
            case MILLISECONDS:
                return dateTime.withNano((dateTime.getNano() / 1_000_000) * 1_000_000);
            default:
                throw new NfException(timeEnum + "不支持的时间单位");
        }
    }

    private static LocalDateTime endOfUnit(LocalDateTime dateTime, TimeEnum timeEnum) {
        switch (timeEnum) {
            case YEARS:
                return dateTime.withDayOfYear(dateTime.toLocalDate().lengthOfYear()).with(LocalTime.MAX);
            case MONTHS:
                return dateTime.withDayOfMonth(dateTime.toLocalDate().lengthOfMonth()).with(LocalTime.MAX);
            case WEEKS:
                return dateTime.with(DayOfWeek.SUNDAY).with(LocalTime.MAX);
            case DAYS:
                return dateTime.with(LocalTime.MAX);
            case HOURS:
                return dateTime.withMinute(59).withSecond(59).withNano(999_999_999);
            case MINUTES:
                return dateTime.withSecond(59).withNano(999_999_999);
            case SECONDS:
                return dateTime.withNano(999_999_999);
            case MILLISECONDS:
                return dateTime.withNano((dateTime.getNano() / 1_000_000) * 1_000_000 + 999_999);
            default:
                throw new NfException(timeEnum + "不支持的时间单位");
        }
    }

    private static long toEpoch(LocalDateTime dateTime, ZoneId zone) {
        return dateTime.atZone(zone).toInstant().toEpochMilli();
    }

    // ==================================================== 结果回写 ====================================================

    @SuppressWarnings("unchecked")
    private static <T> T fromEpoch(long epochMilli, Class<?> targetType, Object original,
                                   ParsedDate source, ZoneId zone) {
        if (targetType == Date.class || Date.class.isAssignableFrom(targetType)) {
            return (T) new Date(epochMilli);
        }
        if (targetType == Long.class || Long.class.isAssignableFrom(targetType)) {
            return (T) Long.valueOf(epochMilli);
        }
        if (targetType == Integer.class || Integer.class.isAssignableFrom(targetType)) {
            String timeStr = String.valueOf(epochMilli);
            if (timeStr.length() > 10) {
                timeStr = timeStr.substring(0, 10);
            }
            return (T) Integer.valueOf(timeStr);
        }
        LocalDateTime localDateTime = Instant.ofEpochMilli(epochMilli).atZone(zone).toLocalDateTime();
        if (targetType == LocalDateTime.class || LocalDateTime.class.isAssignableFrom(targetType)) {
            return (T) localDateTime;
        }
        if (targetType == LocalDate.class || LocalDate.class.isAssignableFrom(targetType)) {
            return (T) localDateTime.toLocalDate();
        }
        if (targetType == String.class || String.class.isAssignableFrom(targetType)) {
            if (original instanceof String) {
                String originalStr = original.toString();
                if (source.timestampDigits == 10) {
                    String timeStr = String.valueOf(epochMilli);
                    if (timeStr.length() > 10) {
                        timeStr = timeStr.substring(0, 10);
                    }
                    return (T) timeStr;
                }
                if (source.timestampDigits == 13) {
                    return (T) String.valueOf(epochMilli);
                }
                if (source.format != null) {
                    return (T) formatDate(epochMilli, source.format, zone);
                }
            }
            return (T) formatDate(epochMilli, DateFormatEnum.DATETIME_PATTERN, zone);
        }
        return null;
    }

    private static String formatDate(long epochMilli, DateFormatEnum format, ZoneId zone) {
        SimpleDateFormat sdf = new SimpleDateFormat(format.getValue());
        sdf.setTimeZone(TimeZone.getTimeZone(zone));
        return sdf.format(new Date(epochMilli));
    }

    private static Long toEpochOrNull(ParsedDate parsed, ZoneId zone) {
        if (parsed == null || parsed.kind == DateKind.LOCAL_TIME) {
            return null;
        }
        if (parsed.kind == DateKind.INSTANT) {
            return parsed.instant.toEpochMilli();
        }
        return parsed.dateTime.atZone(zone).toInstant().toEpochMilli();
    }

    // ==================================================== 间隔计算 ====================================================

    private static Long between(ParsedDate date1, ParsedDate date2, TimeEnum timeEnum, ZoneId zone) {
        boolean localTime1 = date1.kind == DateKind.LOCAL_TIME;
        boolean localTime2 = date2.kind == DateKind.LOCAL_TIME;
        if (localTime1 || localTime2) {
            if (!localTime1 || !localTime2 || !isTimeUnit(timeEnum)) {
                return null;
            }
            return Math.abs(chronoUnit(timeEnum).between(date1.time, date2.time));
        }

        boolean hasInstant = date1.kind == DateKind.INSTANT || date2.kind == DateKind.INSTANT;
        if (!hasInstant) {
            // 纯本地类型：LocalDate 按日历，LocalDate/LocalDateTime 混用按墙钟
            if (date1.kind == DateKind.LOCAL_DATE && date2.kind == DateKind.LOCAL_DATE) {
                return Math.abs(chronoUnit(timeEnum).between(
                        date1.dateTime.toLocalDate(), date2.dateTime.toLocalDate()));
            }
            return Math.abs(chronoUnit(timeEnum).between(date1.dateTime, date2.dateTime));
        }

        Instant instant1 = date1.kind == DateKind.INSTANT
                ? date1.instant
                : date1.dateTime.atZone(zone).toInstant();
        Instant instant2 = date2.kind == DateKind.INSTANT
                ? date2.instant
                : date2.dateTime.atZone(zone).toInstant();
        Instant earlier = instant1.compareTo(instant2) <= 0 ? instant1 : instant2;
        Instant later = instant1.compareTo(instant2) <= 0 ? instant2 : instant1;

        switch (timeEnum) {
            case YEARS:
            case MONTHS:
                return Math.abs(chronoUnit(timeEnum).between(
                        earlier.atZone(zone), later.atZone(zone)));
            case WEEKS:
                return Duration.between(earlier, later).toHours() / (24 * 7);
            case DAYS:
                return Duration.between(earlier, later).toHours() / 24;
            case HOURS:
                return Duration.between(earlier, later).toHours();
            case MINUTES:
                return Duration.between(earlier, later).toMinutes();
            case SECONDS:
                return Duration.between(earlier, later).getSeconds();
            case MILLISECONDS:
                return Duration.between(earlier, later).toMillis();
            default:
                return null;
        }
    }

    private static ChronoUnit chronoUnit(TimeEnum timeEnum) {
        switch (timeEnum) {
            case MILLISECONDS:
                return ChronoUnit.MILLIS;
            case SECONDS:
                return ChronoUnit.SECONDS;
            case MINUTES:
                return ChronoUnit.MINUTES;
            case HOURS:
                return ChronoUnit.HOURS;
            case DAYS:
                return ChronoUnit.DAYS;
            case WEEKS:
                return ChronoUnit.WEEKS;
            case MONTHS:
                return ChronoUnit.MONTHS;
            case YEARS:
                return ChronoUnit.YEARS;
            default:
                return null;
        }
    }

    private static boolean isTimeUnit(TimeEnum timeEnum) {
        return timeEnum == TimeEnum.MILLISECONDS
                || timeEnum == TimeEnum.SECONDS
                || timeEnum == TimeEnum.MINUTES
                || timeEnum == TimeEnum.HOURS;
    }

}
