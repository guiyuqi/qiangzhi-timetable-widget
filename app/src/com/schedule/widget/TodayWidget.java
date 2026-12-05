package com.schedule.widget;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.RemoteViews;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 桌面小组件：显示"今天"的课程。
 * 纯 RemoteViews（不用 Glance）—— 深度定制 launcher 会冻结 Glance 的异步会话。
 */
public class TodayWidget extends AppWidgetProvider {

    public static final String ACTION_REFRESH = "com.schedule.widget.ACTION_REFRESH";
    private static final int MAX_ROWS_CAP = 5;

    /**
     * 按小组件**实际**可用高度估算能放几行。
     * 注意不能用 OPTION_APPWIDGET_MIN_HEIGHT —— 那是最小高度（等于 provider 声明的 minHeight），
     * 不是宿主真正给的高度；Android 12+ 用 OPTION_APPWIDGET_SIZES 才拿得到真实尺寸。
     */
    private static int maxRowsFor(AppWidgetManager mgr, int id) {
        int h = 0;
        try {
            Bundle o = mgr.getAppWidgetOptions(id);
            if (o != null) {
                h = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0);
                java.util.ArrayList<android.util.SizeF> sizes =
                        o.getParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES);
                if (sizes != null) {
                    for (android.util.SizeF s : sizes) {
                        h = Math.max(h, Math.round(s.getHeight()));
                    }
                }
            }
        } catch (Exception ignored) {
            // 拿不到尺寸就按最大算
        }
        if (h <= 0) {
            return MAX_ROWS_CAP;
        }
        // 每行约 37dp，标题+三个分组标签+paddings 约 96dp
        return Math.max(1, Math.min(MAX_ROWS_CAP, (h - 96) / 30));
    }

    @Override
    public void onUpdate(Context ctx, AppWidgetManager mgr, int[] ids) {
        try {
            for (int id : ids) {
                update(ctx, mgr, id);
            }
        } finally {
            // 即使渲染出错也要续下一颗，否则链条一断就永久静止
            WidgetScheduler.schedule(ctx);
        }
    }

    @Override
    public void onEnabled(Context ctx) {
        super.onEnabled(ctx);
        WidgetScheduler.schedule(ctx);
    }

    /** 用户拖动改变尺寸后要重新排版（行数会变）。 */
    @Override
    public void onAppWidgetOptionsChanged(Context ctx, AppWidgetManager mgr,
                                          int id, Bundle newOptions) {
        update(ctx, mgr, id);
    }

    @Override
    public void onDisabled(Context ctx) {
        super.onDisabled(ctx);
        WidgetScheduler.cancel(ctx);
    }

    @Override
    public void onReceive(Context ctx, Intent intent) {
        super.onReceive(ctx, intent);
        if (ACTION_REFRESH.equals(intent.getAction())) {
            try {
                refreshAll(ctx);
            } finally {
                // 关键：闹钟是一次性的，这里不续就再也不会刷新
                WidgetScheduler.schedule(ctx);
            }
        }
    }

    public static void refreshAll(Context ctx) {
        AppWidgetManager mgr = AppWidgetManager.getInstance(ctx);
        int[] ids = mgr.getAppWidgetIds(new ComponentName(ctx, TodayWidget.class));
        for (int id : ids) {
            update(ctx, mgr, id);
        }
    }

    private static void update(Context ctx, AppWidgetManager mgr, int id) {
        ScheduleData data = ScheduleData.get(ctx);
        LocalDate today = LocalDate.now();
        int dow = today.getDayOfWeek().getValue();
        int week = WeekUtil.currentWeek(data);
        List<ScheduleData.Course> all = data.coursesOn(dow, week);

        // ---- 滑动窗口 ----
        // 一天最多可能 5 个大节，但卡片放不下 5 行。
        // 默认显示前 maxRows 门；等前面的课上完，窗口自动下滑显示后 maxRows 门。
        int maxRows = maxRowsFor(mgr, id);
        int start = 0;
        if (all.size() > maxRows) {
            LocalDateTime now = LocalDateTime.now();
            int firstNotEnded = -1;
            for (int i = 0; i < all.size(); i++) {
                if (WeekUtil.endsAt(all.get(i)).isAfter(now)) {
                    firstNotEnded = i;
                    break;
                }
            }
            if (firstNotEnded >= 0) {
                start = Math.min(firstNotEnded, all.size() - maxRows);
            } else {
                start = all.size() - maxRows;   // 都上完了：留最后几门
            }
        }
        int end = Math.min(start + maxRows, all.size());
        List<ScheduleData.Course> shown = all.subList(start, end);

        // ---- 按上午 / 下午分组 ----
        List<ScheduleData.Course> morning = new ArrayList<>();
        List<ScheduleData.Course> afternoon = new ArrayList<>();
        List<ScheduleData.Course> evening = new ArrayList<>();
        for (ScheduleData.Course c : shown) {
            if (c.sectionFrom <= 4) {
                morning.add(c);          // 大节 1-2
            } else if (c.sectionFrom <= 8) {
                afternoon.add(c);        // 大节 3-4
            } else {
                evening.add(c);          // 大节 5+
            }
        }

        RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.widget_today);
        rv.setTextViewText(R.id.w_title, "今天 · 周" + WeekUtil.weekdayCn(dow));
        rv.setTextViewText(R.id.w_week, "第" + week + "周");

        rv.removeAllViews(R.id.w_morning_list);
        rv.removeAllViews(R.id.w_afternoon_list);
        rv.removeAllViews(R.id.w_evening_list);
        fillGroup(ctx, rv, R.id.w_morning, R.id.w_morning_list, morning);
        fillGroup(ctx, rv, R.id.w_afternoon, R.id.w_afternoon_list, afternoon);
        fillGroup(ctx, rv, R.id.w_evening, R.id.w_evening_list, evening);

        boolean empty = morning.isEmpty() && afternoon.isEmpty() && evening.isEmpty();
        rv.setViewVisibility(R.id.w_empty, empty ? View.VISIBLE : View.GONE);

        Intent it = new Intent(ctx, MainActivity.class);
        it.setData(Uri.parse("widget://today/" + id));
        PendingIntent pi = PendingIntent.getActivity(ctx, 1000 + id, it,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        rv.setOnClickPendingIntent(R.id.w_root, pi);

        mgr.updateAppWidget(id, rv);
    }

    /** 往某个分组里塞课程行；分组为空则整块隐藏。 */
    private static void fillGroup(Context ctx, RemoteViews rv, int groupId, int listId,
                                  List<ScheduleData.Course> list) {
        if (list.isEmpty()) {
            rv.setViewVisibility(groupId, View.GONE);
            return;
        }
        rv.setViewVisibility(groupId, View.VISIBLE);
        java.time.LocalDateTime now = java.time.LocalDateTime.now();
        for (ScheduleData.Course c : list) {
            boolean done = WeekUtil.endsAt(c).isBefore(now);
            // 已下课用另一套行布局（RemoteViews 不允许运行时 setBackgroundResource）
            RemoteViews row = new RemoteViews(ctx.getPackageName(),
                    done ? R.layout.widget_row_done : R.layout.widget_row);
            row.setTextViewText(R.id.w_row_sec, c.sections());
            row.setTextViewText(R.id.w_row_name, c.name);
            String sub = c.room;
            if (c.teacher != null && !c.teacher.isEmpty()) {
                sub = c.teacher + " · " + c.room;
            }
            row.setTextViewText(R.id.w_row_room, sub);

            // 已经过了下课时间：文字变灰，视觉上后退
            if (done) {
                row.setTextColor(R.id.w_row_name, ctx.getColor(R.color.w_text_done));
                row.setTextColor(R.id.w_row_room, ctx.getColor(R.color.w_accent_done));
                row.setTextColor(R.id.w_row_sec, ctx.getColor(R.color.w_accent_done));
            } else {
                row.setTextColor(R.id.w_row_name, ctx.getColor(R.color.w_text));
                row.setTextColor(R.id.w_row_room, ctx.getColor(R.color.w_text_sub));
                row.setTextColor(R.id.w_row_sec, ctx.getColor(R.color.w_accent));
            }
            rv.addView(listId, row);
        }
    }
}
