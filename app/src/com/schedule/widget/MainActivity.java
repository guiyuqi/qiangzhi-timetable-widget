package com.schedule.widget;

import android.app.Activity;
import android.app.AlertDialog;
import android.widget.DatePicker;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;

/** 大页面：本周课表（可切周）+ 考试安排。 */
public class MainActivity extends Activity {

    private static final DateTimeFormatter MD = DateTimeFormatter.ofPattern("MM/dd");

    private ScheduleData data;
    private int week;
    private TextView titleView;
    private LinearLayout content;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        data = ScheduleData.get(this);
        week = WeekUtil.currentWeek(data);
        buildUi();
        render();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(getColor(R.color.bg));

        // ---- 顶部导航 ----
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(getColor(R.color.primary));
        bar.setPadding(dp(8), dp(10), dp(8), dp(10));

        Button prev = makeNavButton("◀");
        prev.setOnClickListener(v -> shift(-1));

        titleView = new TextView(this);
        titleView.setTextColor(Color.WHITE);
        titleView.setTextSize(17);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        titleView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleView.setLayoutParams(tlp);
        titleView.setOnClickListener(v -> pickDate());

        Button next = makeNavButton("▶");
        next.setOnClickListener(v -> shift(1));

        bar.addView(prev);
        bar.addView(titleView);
        bar.addView(next);
        root.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // ---- 回到本周 ----
        LinearLayout sub = new LinearLayout(this);
        sub.setOrientation(LinearLayout.HORIZONTAL);
        sub.setGravity(Gravity.CENTER_VERTICAL);
        sub.setPadding(dp(14), dp(8), dp(14), dp(8));

        TextView termView = new TextView(this);
        termView.setText(data.term.isEmpty() ? "" : ("学期 " + data.term));
        termView.setTextColor(getColor(R.color.text_sub));
        termView.setTextSize(12);
        termView.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        sub.addView(termView);
        sub.addView(actionLink("刷新", v -> refreshAll()));
        sub.addView(pinWidgetButton());
        sub.addView(actionLink("本周", v -> {
            week = WeekUtil.currentWeek(data);
            render();
        }));
        root.addView(sub);

        // ---- 内容区 ----
        ScrollView sv = new ScrollView(this);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(10), 0, dp(10), dp(16));
        sv.addView(content);
        root.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
    }

    /** 顶部的小文字按钮。 */
    private TextView actionLink(String text, View.OnClickListener l) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(getColor(R.color.primary));
        tv.setTextSize(13);
        tv.setPadding(dp(7), dp(4), dp(7), dp(4));
        tv.setOnClickListener(l);
        return tv;
    }

    /**
     * 重新读数据并重推小组件。
     * 换了 schedule.json 之后不用重装：push 进去 → 打开 App 点「刷新」。
     */
    private void refreshAll() {
        ScheduleData.reset();
        data = ScheduleData.get(this);
        TodayWidget.refreshAll(this);
        WidgetScheduler.schedule(this);
        week = WeekUtil.currentWeek(data);
        render();
        Toast.makeText(this, "已刷新", Toast.LENGTH_SHORT).show();
    }

    /** 「添加到桌面」：用系统 pin 小组件流程，绕开各家 launcher 藏得深的入口。 */
    private View pinWidgetButton() {
        TextView tv = new TextView(this);
        tv.setText("添加到桌面");
        tv.setTextColor(getColor(R.color.primary));
        tv.setTextSize(13);
        tv.setPadding(dp(8), dp(4), dp(8), dp(4));
        tv.setOnClickListener(v -> pinWidget());
        return tv;
    }

    private void pinWidget() {
        if (Build.VERSION.SDK_INT < 26) {
            Toast.makeText(this, "系统版本过低，请长按桌面添加", Toast.LENGTH_LONG).show();
            return;
        }
        AppWidgetManager awm = AppWidgetManager.getInstance(this);
        if (!awm.isRequestPinAppWidgetSupported()) {
            Toast.makeText(this,
                    "当前桌面不支持自动添加。可试：长按桌面空白 → 小工具 / 双指捏合桌面 → 小工具",
                    Toast.LENGTH_LONG).show();
            return;
        }
        ComponentName cn = new ComponentName(this, TodayWidget.class);
        boolean ok = awm.requestPinAppWidget(cn, null, null);
        Toast.makeText(this,
                ok ? "请在桌面弹出的提示里点「添加」" : "请求失败，请长按桌面手动添加",
                Toast.LENGTH_LONG).show();
    }

    /**
     * 点标题里的日期，选一天就跳到那一天所在的周。
     * 用 AlertDialog 嵌 DatePicker：这样标题能实时显示「选中日期属于第几周」，
     * 系统 DatePickerDialog 的对话标题会被它自带的日期头盖住。
     */
    private void pickDate() {
        LocalDate init = data.week1Monday != null
                ? data.week1Monday.plusWeeks(week - 1L)
                : LocalDate.now();

        DatePicker dp = new DatePicker(this);
        dp.init(init.getYear(), init.getMonthValue() - 1, init.getDayOfMonth(), null);

        AlertDialog.Builder b = new AlertDialog.Builder(this);
        b.setTitle(weekHint(init));
        b.setView(dp);
        b.setPositiveButton("确定", (d, w) -> jumpToDate(
                LocalDate.of(dp.getYear(), dp.getMonth() + 1, dp.getDayOfMonth())));
        b.setNegativeButton("取消", null);

        AlertDialog dialog = b.create();
        dp.setOnDateChangedListener((v, y, m, d) ->
                dialog.setTitle(weekHint(LocalDate.of(y, m + 1, d))));
        dialog.show();
    }

    /** 「第 N 周  11/16 - 11/22」；不在学期内则明确提示。 */
    private String weekHint(LocalDate day) {
        if (data.week1Monday == null) {
            return "选择日期";
        }
        int w = (int) (ChronoUnit.WEEKS.between(data.week1Monday, WeekUtil.mondayOf(day)) + 1);
        int max = Math.max(data.totalWeeks, 1);
        if (w < 1 || w > max) {
            return "选择日期 · 不在本学期（第1-" + max + "周）";
        }
        LocalDate mon = WeekUtil.mondayOf(day);
        return "第 " + w + " 周   " + MD.format(mon) + " - " + MD.format(mon.plusDays(6));
    }

    private void jumpToDate(LocalDate picked) {
        if (data.week1Monday == null) {
            week = WeekUtil.currentWeek(data);
            render();
            return;
        }
        int nw = (int) (ChronoUnit.WEEKS.between(data.week1Monday,
                WeekUtil.mondayOf(picked)) + 1);
        int max = Math.max(data.totalWeeks, 1);
        if (nw < 1 || nw > max) {
            Toast.makeText(this, "该日期不在本学期范围内（第1-" + max + "周）",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        week = nw;
        render();
    }

    private Button makeNavButton(String text) {        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(16);
        b.setTextColor(Color.WHITE);
        b.setBackground(null);
        b.setMinWidth(dp(48));
        b.setMinimumWidth(dp(48));
        return b;
    }

    private void shift(int delta) {
        int nw = week + delta;
        if (nw < 1) {
            Toast.makeText(this, "已经是第 1 周", Toast.LENGTH_SHORT).show();
            return;
        }
        if (nw > Math.max(data.totalWeeks, 1)) {
            Toast.makeText(this, "已经是最后一周", Toast.LENGTH_SHORT).show();
            return;
        }
        week = nw;
        render();
    }

    private void render() {
        content.removeAllViews();

        LocalDate monday = data.week1Monday == null ? null
                : data.week1Monday.plusWeeks(week - 1L);
        String range = "";
        if (monday != null) {
            range = "  " + MD.format(monday) + " - " + MD.format(monday.plusDays(6));
        }
        titleView.setText("第 " + week + " 周" + range);

        int todayDow = LocalDate.now().getDayOfWeek().getValue();
        boolean isCurrentWeek = (week == WeekUtil.currentWeek(data));
        int shown = 0;

        for (int day = 1; day <= 7; day++) {
            List<ScheduleData.Course> list = data.coursesOn(day, week);
            if (list.isEmpty()) {
                continue;
            }
            shown += list.size();

            boolean isToday = isCurrentWeek && day == todayDow;
            String dateStr = "";
            if (monday != null) {
                dateStr = "  " + MD.format(monday.plusDays(day - 1));
            }

            TextView head = new TextView(this);
            head.setText("周" + WeekUtil.weekdayCn(day) + dateStr);
            head.setTextSize(14);
            head.setTypeface(Typeface.DEFAULT_BOLD);
            head.setTextColor(isToday ? getColor(R.color.primary) : getColor(R.color.text));
            head.setPadding(dp(6), dp(12), dp(6), dp(4));
            content.addView(head);

            for (ScheduleData.Course c : list) {
                content.addView(courseCard(c, isToday));
            }
        }

        if (shown == 0) {
            TextView tv = new TextView(this);
            tv.setText("本周没有课");
            tv.setTextColor(getColor(R.color.text_sub));
            tv.setTextSize(14);
            tv.setPadding(dp(6), dp(24), dp(6), dp(24));
            tv.setGravity(Gravity.CENTER);
            content.addView(tv);
        }

        // ---- 考试安排 ----
        if (!data.exams.isEmpty()) {
            TextView head = new TextView(this);
            head.setText(getString(R.string.exams_title) + "  共 " + data.exams.size() + " 场");
            head.setTextSize(14);
            head.setTypeface(Typeface.DEFAULT_BOLD);
            head.setTextColor(getColor(R.color.text));
            head.setPadding(dp(6), dp(20), dp(6), dp(6));
            content.addView(head);

            for (ScheduleData.Exam e : data.exams) {
                content.addView(examCard(e));
            }
        }

        if (!data.floating.isEmpty()) {
            TextView head = new TextView(this);
            head.setText("无课表课程");
            head.setTextSize(14);
            head.setTypeface(Typeface.DEFAULT_BOLD);
            head.setTextColor(getColor(R.color.text));
            head.setPadding(dp(6), dp(20), dp(6), dp(6));
            content.addView(head);
            for (String f : data.floating) {
                TextView tv = new TextView(this);
                tv.setText("· " + f);
                tv.setTextSize(12);
                tv.setTextColor(getColor(R.color.text_sub));
                tv.setPadding(dp(10), dp(4), dp(6), dp(4));
                content.addView(tv);
            }
        }
    }

    private View courseCard(ScheduleData.Course c, boolean highlight) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setBackgroundResource(R.drawable.card_bg);
        if (highlight) {
            card.setBackgroundColor(getColor(R.color.today_hl));
        }
        card.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(5);
        card.setLayoutParams(lp);

        TextView sec = new TextView(this);
        sec.setText(c.sections());
        sec.setTextSize(12);
        sec.setTextColor(getColor(R.color.primary));
        sec.setTypeface(Typeface.DEFAULT_BOLD);
        sec.setMinWidth(dp(38));
        card.addView(sec);

        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView name = new TextView(this);
        name.setText(c.name);
        name.setTextSize(15);
        name.setTextColor(getColor(R.color.text));
        mid.addView(name);

        StringBuilder sb = new StringBuilder();
        if (c.room != null && !c.room.isEmpty()) {
            sb.append(c.room);
        }
        if (c.teacher != null && !c.teacher.isEmpty()) {
            if (sb.length() > 0) {
                sb.append(" · ");
            }
            sb.append(c.teacher);
        }
        if (!c.weeksText.isEmpty()) {
            if (sb.length() > 0) {
                sb.append(" · ");
            }
            sb.append(c.weeksText);
        }
        TextView info = new TextView(this);
        info.setText(sb.toString());
        info.setTextSize(11);
        info.setTextColor(getColor(R.color.text_sub));
        mid.addView(info);

        card.addView(mid);
        return card;
    }

    private View examCard(ScheduleData.Exam e) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.card_bg);
        card.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(5);
        card.setLayoutParams(lp);

        TextView name = new TextView(this);
        name.setText(e.name);
        name.setTextSize(15);
        name.setTextColor(getColor(R.color.text));
        card.addView(name);

        TextView time = new TextView(this);
        time.setText(e.time + "  " + e.room);
        time.setTextSize(12);
        time.setTextColor(getColor(R.color.accent));
        card.addView(time);

        TextView meta = new TextView(this);
        StringBuilder sb = new StringBuilder();
        if (!e.type.isEmpty()) {
            sb.append(e.type);
        }
        if (!e.teacher.isEmpty()) {
            if (sb.length() > 0) {
                sb.append(" · ");
            }
            sb.append(e.teacher);
        }
        if (!e.seat.isEmpty()) {
            if (sb.length() > 0) {
                sb.append(" · ");
            }
            sb.append("座位 ").append(e.seat);
        }
        meta.setText(sb.toString());
        meta.setTextSize(11);
        meta.setTextColor(getColor(R.color.text_sub));
        card.addView(meta);

        return card;
    }
}
