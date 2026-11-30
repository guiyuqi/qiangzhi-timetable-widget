package com.schedule.widget;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * 小组件刷新调度。
 *
 * updatePeriodMillis 最小只有 30 分钟且不保证准时，表达不了"上下课"这种时刻，
 * 所以这里用 AlarmManager 在课程边界单次触发、触发后自续下一颗；
 * 同时设 1 小时上限兜底，避免长时间不刷新。
 */
public class WidgetScheduler {
    private static final String TAG = "WidgetScheduler";
    private static final long MAX_GAP_MS = 60L * 60L * 1000L;

    public static void schedule(Context ctx) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) {
            return;
        }
        long at = nextTriggerAt(ctx);
        PendingIntent pi = pending(ctx);
        try {
            boolean exact;
            if (Build.VERSION.SDK_INT >= 31) {
                exact = am.canScheduleExactAlarms();
            } else {
                exact = true;
            }
            if (exact) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            }
        } catch (SecurityException e) {
            Log.w(TAG, "精确闹钟被拒，降级为不精确", e);
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
        }
    }

    private static PendingIntent pending(Context ctx) {
        Intent i = new Intent(ctx, TodayWidget.class);
        i.setAction(TodayWidget.ACTION_REFRESH);
        return PendingIntent.getBroadcast(ctx, 42, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** 最后一个小组件被移除时取消闹钟。 */
    public static void cancel(Context ctx) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) {
            return;
        }
        am.cancel(pending(ctx));
    }

    private static long nextTriggerAt(Context ctx) {
        ScheduleData data = ScheduleData.get(ctx);
        LocalDateTime now = LocalDateTime.now();
        LocalDate today = now.toLocalDate();
        int week = WeekUtil.currentWeek(data);
        int dow = now.getDayOfWeek().getValue();

        LocalDateTime best = now.plusNanos(MAX_GAP_MS * 1_000_000L);

        for (ScheduleData.Course c : data.coursesOn(dow, week)) {
            LocalDateTime start = at(today, c.sectionFrom, true).minusMinutes(1);
            LocalDateTime end = at(today, c.sectionTo, false).plusMinutes(1);
            for (LocalDateTime t : new LocalDateTime[]{start, end}) {
                if (t.isAfter(now) && t.isBefore(best)) {
                    best = t;
                }
            }
        }

        // 跨天时零点后刷新一次，让"今天"翻篇
        LocalDateTime midnight = today.plusDays(1).atTime(0, 5);
        if (midnight.isAfter(now) && midnight.isBefore(best)) {
            best = midnight;
        }
        return best.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }

    private static LocalDateTime at(LocalDate date, int section, boolean start) {
        int idx = Math.min(Math.max(section, 1), WeekUtil.SECTION_TIME.length) - 1;
        int[] t = WeekUtil.SECTION_TIME[idx];
        return date.atTime(start ? t[0] : t[2], start ? t[1] : t[3]);
    }
}
