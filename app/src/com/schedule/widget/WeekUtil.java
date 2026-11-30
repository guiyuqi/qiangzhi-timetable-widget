package com.schedule.widget;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

/** 周次与节次时间的换算（节次时间表为常用排布，仅用于定时刷新，不影响展示内容）。 */
public class WeekUtil {

    /**
     * 第 1..10 节的时间：{开始时, 开始分, 结束时, 结束分}。
     * 本校作息：大节开始于 8:00 / 10:00 / 14:30 / 16:30 / 19:30，
     * 每大节 = 45 分钟 + 10 分钟课间 + 45 分钟。
     */
    public static final int[][] SECTION_TIME = {
            {8, 0, 8, 45},     // 1  大节1 前
            {8, 55, 9, 40},    // 2  大节1 后
            {10, 0, 10, 45},   // 3  大节2 前
            {10, 55, 11, 40},  // 4  大节2 后
            {14, 30, 15, 15},  // 5  大节3 前
            {15, 25, 16, 10},  // 6  大节3 后
            {16, 30, 17, 15},  // 7  大节4 前
            {17, 25, 18, 10},  // 8  大节4 后
            {19, 30, 20, 15},  // 9  大节5 前
            {20, 25, 21, 10}   // 10 大节5 后
    };

    public static final String[] WEEKDAY = {"一", "二", "三", "四", "五", "六", "日"};

    public static LocalDate mondayOf(LocalDate d) {
        return d.minusDays(d.getDayOfWeek().getValue() - 1);
    }

    /** 今天属于第几周：由 schedule.json 里的第 1 周周一推算，纯本地计算。 */
    public static int currentWeek(ScheduleData data) {
        if (data.week1Monday == null) {
            return Math.max(1, data.currentWeekAtFetch);
        }
        long w = ChronoUnit.WEEKS.between(data.week1Monday, mondayOf(LocalDate.now())) + 1;
        return (int) Math.max(1, w);
    }

    public static String weekdayCn(int dayOfWeek) {
        int i = Math.min(Math.max(dayOfWeek, 1), 7) - 1;
        return WEEKDAY[i];
    }

    /** 某节课（今天）的开始时刻。 */
    public static LocalDateTime startsAt(ScheduleData.Course c) {
        int idx = Math.min(Math.max(c.sectionFrom, 1), SECTION_TIME.length) - 1;
        int[] t = SECTION_TIME[idx];
        return LocalDate.now().atTime(t[0], t[1]);
    }

    /** 某节课（今天）的结束时刻。 */
    public static LocalDateTime endsAt(ScheduleData.Course c) {
        int idx = Math.min(Math.max(c.sectionTo, 1), SECTION_TIME.length) - 1;
        int[] t = SECTION_TIME[idx];
        return LocalDate.now().atTime(t[2], t[3]);
    }
}
