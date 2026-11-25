package com.gitee.huanminabc.test.nullchain.leaf.date;

import com.gitee.huanminabc.nullchain.Null;
import com.gitee.huanminabc.nullchain.common.NullDateFormat;
import com.gitee.huanminabc.nullchain.core.NullChain;
import com.gitee.huanminabc.nullchain.enums.DateOffsetEnum;
import com.gitee.huanminabc.nullchain.enums.TimeEnum;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.TimeZone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * B4-2、B4-6、B4-7：时间单位换算、日期偏移时区/日历语义、日期间隔输入类型与字符串格式复用。
 */
public class NullDateFormatContractTest {

    private TimeZone originalZone;

    @BeforeEach
    public void saveZone() {
        originalZone = TimeZone.getDefault();
    }

    @AfterEach
    public void restoreZone() {
        TimeZone.setDefault(originalZone);
    }

    private static void setZone(String zone) {
        TimeZone.setDefault(TimeZone.getTimeZone(zone));
    }

    @Test
    public void timeEnumShouldUseAverageGregorianUnitsAndSaturateOnce() {
        assertEquals(0L, TimeEnum.WEEKS.toMonths(4));
        assertEquals(1L, TimeEnum.WEEKS.toMonths(5));
        assertEquals(0L, TimeEnum.WEEKS.toMonths(-4));
        assertEquals(-1L, TimeEnum.WEEKS.toMonths(-5));

        assertEquals(1L, TimeEnum.MONTHS.toYears(12));
        assertEquals(-1L, TimeEnum.MONTHS.toYears(-12));
        assertEquals(12L, TimeEnum.YEARS.toMonths(1));

        assertEquals(Long.MAX_VALUE, TimeEnum.DAYS.toMillis(Long.MAX_VALUE));
        assertEquals(Long.MIN_VALUE, TimeEnum.DAYS.toMillis(Long.MIN_VALUE));
        assertEquals(2121229733932390583L, TimeEnum.WEEKS.toMonths(Long.MAX_VALUE));
        assertEquals(0L, TimeEnum.MONTHS.toYears(0));
    }

    @Test
    public void monthOffsetShouldFollowLocalCalendar() throws Exception {
        setZone("UTC");

        assertEquals(LocalDate.of(2023, 3, 15),
                NullDateFormat.dateOffset(LocalDate.of(2023, 1, 15), DateOffsetEnum.ADD, 2, TimeEnum.MONTHS));
        assertEquals(LocalDate.of(2023, 2, 28),
                NullDateFormat.dateOffset(LocalDate.of(2023, 1, 31), DateOffsetEnum.ADD, 1, TimeEnum.MONTHS));
        assertEquals(LocalDate.of(2024, 2, 29),
                NullDateFormat.dateOffset(LocalDate.of(2024, 1, 31), DateOffsetEnum.ADD, 1, TimeEnum.MONTHS));
        assertEquals(LocalDate.of(2025, 2, 28),
                NullDateFormat.dateOffset(LocalDate.of(2024, 2, 29), DateOffsetEnum.ADD, 1, TimeEnum.YEARS));
    }

    @Test
    public void dateOffsetShouldUseCalendarDaysAndFixedHoursAcrossDst() throws Exception {
        setZone("America/New_York");

        Date beforeSpring = Date.from(Instant.parse("2024-03-09T17:00:00Z")); // 12:00 EST
        assertEquals(Instant.parse("2024-03-10T16:00:00Z").toEpochMilli(),
                NullDateFormat.dateOffset(beforeSpring, DateOffsetEnum.ADD, 1, TimeEnum.DAYS).getTime(),
                "日历日应保持本地 12:00，实际经过 23 小时");
        assertEquals(Instant.parse("2024-03-10T17:00:00Z").toEpochMilli(),
                NullDateFormat.dateOffset(beforeSpring, DateOffsetEnum.ADD, 24, TimeEnum.HOURS).getTime(),
                "小时应按固定时长");

        Date beforeFall = Date.from(Instant.parse("2024-11-02T16:00:00Z")); // 12:00 EDT
        assertEquals(Instant.parse("2024-11-03T17:00:00Z").toEpochMilli(),
                NullDateFormat.dateOffset(beforeFall, DateOffsetEnum.ADD, 1, TimeEnum.DAYS).getTime(),
                "日历日应保持本地 12:00，实际经过 25 小时");
        assertEquals(Instant.parse("2024-11-03T16:00:00Z").toEpochMilli(),
                NullDateFormat.dateOffset(beforeFall, DateOffsetEnum.ADD, 24, TimeEnum.HOURS).getTime());
    }

    @Test
    public void fixedHourOffsetShouldPreserveInstantInDstOverlap() throws Exception {
        setZone("America/New_York");
        long overlapInstant = Instant.parse("2024-11-03T06:30:00Z").toEpochMilli();
        long oneHourEarlier = Instant.parse("2024-11-03T05:30:00Z").toEpochMilli();

        Date date = new Date(overlapInstant);
        assertEquals(overlapInstant,
                NullDateFormat.dateOffset(date, DateOffsetEnum.ADD, 0, TimeEnum.HOURS).getTime());
        assertEquals(overlapInstant,
                NullDateFormat.dateOffset(new Date(oneHourEarlier), DateOffsetEnum.ADD, 1, TimeEnum.HOURS).getTime());

        assertEquals(Long.valueOf(overlapInstant),
                NullDateFormat.dateOffset(overlapInstant, DateOffsetEnum.ADD, 0, TimeEnum.HOURS));
        assertEquals(Long.valueOf(overlapInstant),
                NullDateFormat.dateOffset(oneHourEarlier, DateOffsetEnum.ADD, 1, TimeEnum.HOURS));
    }

    @Test
    public void startEndShouldAlignLocalDayAndCombineWithOffset() throws Exception {
        setZone("America/New_York");

        Date instant = Date.from(Instant.parse("2024-03-10T06:30:00Z")); // 01:30 EST
        assertEquals(Instant.parse("2024-03-10T05:00:00Z").toEpochMilli(),
                NullDateFormat.dateOffset(instant, DateOffsetEnum.START, 0, TimeEnum.DAYS).getTime());
        assertEquals(Instant.parse("2024-03-11T03:59:59.999Z").toEpochMilli(),
                NullDateFormat.dateOffset(instant, DateOffsetEnum.END, 0, TimeEnum.DAYS).getTime(),
                "夏令时开始日本地日长为 23 小时");

        LocalDateTime local = LocalDateTime.of(2024, 3, 10, 15, 30);
        assertEquals(LocalDateTime.of(2024, 3, 11, 0, 0),
                NullDateFormat.dateOffset(local, DateOffsetEnum.START_ADD, 1, TimeEnum.DAYS));
        assertEquals(LocalDateTime.of(2024, 3, 9, 23, 59, 59, 999_000_000),
                NullDateFormat.dateOffset(local, DateOffsetEnum.END_SUB, 1, TimeEnum.DAYS));
    }

    @Test
    public void chainedOffsetShouldCaptureZoneAtFirstExecution() throws Exception {
        setZone("UTC");
        Date instant = Date.from(Instant.parse("2024-01-01T12:00:00Z"));
        NullChain<Date> chain = Null.of(instant).dateOffset(DateOffsetEnum.START, TimeEnum.DAYS);

        setZone("Asia/Shanghai");
        Date result = chain.get();

        assertEquals(Instant.parse("2023-12-31T16:00:00Z").toEpochMilli(), result.getTime(),
                "dateOffset 节点应在首次执行时使用当时系统默认区");
    }

    @Test
    public void stringDateOffsetShouldKeepOriginalFormat() throws Exception {
        setZone("UTC");

        assertEquals("2024-03-01",
                NullDateFormat.dateOffset("2024-02-29", DateOffsetEnum.ADD, 1, TimeEnum.DAYS));
        assertEquals("2024-02-01 01:00:00",
                NullDateFormat.dateOffset("2024-01-31 23:00:00", DateOffsetEnum.ADD, 2, TimeEnum.HOURS));
        assertEquals("1709251200",
                NullDateFormat.dateOffset("1709164800", DateOffsetEnum.ADD, 1, TimeEnum.DAYS));
        assertEquals("1709251200000",
                NullDateFormat.dateOffset("1709164800000", DateOffsetEnum.ADD, 1, TimeEnum.DAYS));
    }

    @Test
    public void stringDateOffsetShouldParseOriginalInputOnlyOnce() throws Exception {
        List<Long> offsetCalls = Collections.synchronizedList(new ArrayList<Long>());
        TimeZone.setDefault(new CountingTimeZone(offsetCalls));

        assertEquals("2024-03-01",
                NullDateFormat.dateOffset("2024-02-29", DateOffsetEnum.ADD, 1, TimeEnum.DAYS));

        // SimpleDateFormat 每次解析都会用解析结果查询一次时区偏移；重复解析会再次出现同一时间戳
        long parsedInstant = Instant.parse("2024-02-29T00:00:00Z").toEpochMilli();
        long parseMarkers = 0;
        for (Long offsetCall : offsetCalls) {
            if (offsetCall == parsedInstant) {
                parseMarkers++;
            }
        }
        assertEquals(1, parseMarkers, "原输入只应解析一次");
    }

    @Test
    public void dateBetweenShouldSupportLocalTimeAndInstantSemantics() {
        setZone("America/New_York");

        assertEquals(Long.valueOf(1),
                NullDateFormat.dateBetween(LocalTime.NOON, LocalTime.of(13, 0), TimeEnum.HOURS));
        assertEquals(Long.valueOf(1),
                NullDateFormat.dateBetween(LocalTime.of(13, 0), LocalTime.NOON, TimeEnum.HOURS));
        assertNull(NullDateFormat.dateBetween(LocalTime.NOON, LocalTime.of(13, 0), TimeEnum.DAYS));
        assertNull(NullDateFormat.dateBetween(LocalTime.NOON, LocalDate.of(2024, 1, 1), TimeEnum.HOURS));

        Instant instant = Instant.parse("2024-01-01T00:00:00Z");
        ZonedDateTime shanghai = instant.atZone(ZoneId.of("Asia/Shanghai"));
        ZonedDateTime utc = instant.atZone(ZoneId.of("UTC"));
        assertEquals(Long.valueOf(0), NullDateFormat.dateBetween(shanghai, utc, TimeEnum.DAYS));
    }

    @Test
    public void dateBetweenInstantDaysWeeksShouldUseFullDurations() {
        setZone("America/New_York");

        Instant start = Instant.parse("2024-03-10T05:00:00Z");
        Instant twentyThreeHours = start.plusSeconds(23 * 3600);
        Instant twentyFourHours = start.plusSeconds(24 * 3600);
        Instant oneHundredSixtySevenHours = start.plusSeconds(167 * 3600);
        Instant oneHundredSixtyEightHours = start.plusSeconds(168 * 3600);

        assertEquals(Long.valueOf(0), NullDateFormat.dateBetween(start, twentyThreeHours, TimeEnum.DAYS));
        assertEquals(Long.valueOf(1), NullDateFormat.dateBetween(start, twentyFourHours, TimeEnum.DAYS));
        assertEquals(Long.valueOf(0), NullDateFormat.dateBetween(start, oneHundredSixtySevenHours, TimeEnum.WEEKS));
        assertEquals(Long.valueOf(1), NullDateFormat.dateBetween(start, oneHundredSixtyEightHours, TimeEnum.WEEKS));

        assertEquals(NullDateFormat.dateBetween(twentyFourHours, start, TimeEnum.DAYS),
                NullDateFormat.dateBetween(start, twentyFourHours, TimeEnum.DAYS), "交换输入应保持对称");
    }

    @Test
    public void dateBetweenPureLocalDateShouldUseCalendarDays() {
        setZone("America/New_York");

        assertEquals(Long.valueOf(2),
                NullDateFormat.dateBetween(LocalDate.of(2024, 3, 9), LocalDate.of(2024, 3, 11), TimeEnum.DAYS));
        assertNull(NullDateFormat.dateBetween(LocalDate.of(2024, 3, 9), LocalDate.of(2024, 3, 11), TimeEnum.HOURS));
        assertEquals(Long.valueOf(12),
                NullDateFormat.dateBetween(LocalDate.of(2024, 1, 1),
                        LocalDateTime.of(2024, 1, 1, 12, 0), TimeEnum.HOURS));
    }

    @Test
    public void dateBetweenShouldRecognizeSupportedStringAndTimestampInputs() {
        setZone("UTC");

        assertEquals(Long.valueOf(1),
                NullDateFormat.dateBetween("2024-01-01", "2024-01-02", TimeEnum.DAYS));
        assertEquals(Long.valueOf(2),
                NullDateFormat.dateBetween("2024-01-01 00:00:00", "2024-01-01 02:00:00", TimeEnum.HOURS));
        assertEquals(Long.valueOf(1),
                NullDateFormat.dateBetween("1704067200", "1704070800", TimeEnum.HOURS));
        assertEquals(Long.valueOf(1),
                NullDateFormat.dateBetween("1704067200000", "1704070800000", TimeEnum.HOURS));
        assertEquals(Long.valueOf(8),
                NullDateFormat.dateBetween("2024-01-01T00:00:00.000+08",
                        "2024-01-01T00:00:00.000+00", TimeEnum.HOURS));
    }

    @Test
    public void dateBetweenMonthsWithInstantShouldUseCapturedZoneCalendar() {
        Instant start = Instant.parse("2024-01-31T16:30:00Z");
        Instant end = Instant.parse("2024-02-29T16:30:00Z");

        setZone("Asia/Shanghai");
        assertEquals(Long.valueOf(1), NullDateFormat.dateBetween(start, end, TimeEnum.MONTHS));

        setZone("UTC");
        assertEquals(Long.valueOf(0), NullDateFormat.dateBetween(start, end, TimeEnum.MONTHS));
    }

    @Test
    public void dateFormatShouldStillFormatSupportedValues() {
        setZone("UTC");
        assertEquals("2024-01-02 12:00:00",
                NullDateFormat.toString(LocalDateTime.of(2024, 1, 2, 12, 0),
                        com.gitee.huanminabc.nullchain.enums.DateFormatEnum.DATETIME_PATTERN));
        assertNotNull(NullDateFormat.dateCompare("2024-01-01", "2024-01-02"));
        assertThrows(IllegalArgumentException.class, () -> DateOffsetEnum.valueOf("NOT_SUPPORTED"));
    }

    /**
     * 记录时区偏移查询的探针；{@link java.text.SimpleDateFormat} 每次解析都会用解析结果查询一次偏移。
     */
    private static final class CountingTimeZone extends TimeZone {
        private static final long serialVersionUID = 1L;

        private final List<Long> offsetCalls;

        private CountingTimeZone(List<Long> offsetCalls) {
            this.offsetCalls = offsetCalls;
        }

        @Override
        public int getOffset(int era, int year, int month, int day, int dayOfWeek, int milliseconds) {
            return 0;
        }

        @Override
        public int getOffset(long date) {
            offsetCalls.add(date);
            return 0;
        }

        @Override
        public void setRawOffset(int offsetMillis) {
        }

        @Override
        public int getRawOffset() {
            return 0;
        }

        @Override
        public boolean useDaylightTime() {
            return false;
        }

        @Override
        public boolean inDaylightTime(Date date) {
            return false;
        }

        @Override
        public String getID() {
            return "UTC";
        }
    }
}
