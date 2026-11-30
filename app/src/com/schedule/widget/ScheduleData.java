package com.schedule.widget;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 课表数据容器：从 assets/schedule.json 读取（由 PC 端 fetch.py + parse.py 生成）。
 * 小组件与 Activity 都只用本地数据，运行期不联网。
 */
public class ScheduleData {
    private static final String TAG = "ScheduleData";
    private static ScheduleData sInstance;

    public String term = "";
    public LocalDate week1Monday;
    public int totalWeeks = 20;
    public int currentWeekAtFetch = 1;
    public final List<Course> courses = new ArrayList<>();
    public final List<Exam> exams = new ArrayList<>();
    public final List<String> floating = new ArrayList<>();

    public static class Course {
        public String code = "";
        public String name = "";
        public String teacher = "";
        public String room = "";
        public String group = "";
        public String weeksText = "";
        public String parity = "";
        public int day;           // 1=周一 .. 7=周日
        public int sectionFrom;   // 起始节
        public int sectionTo;     // 结束节
        public List<Integer> weeks = new ArrayList<>();

        public boolean inWeek(int w) {
            return weeks.contains(w);
        }

        public String sections() {
            return sectionFrom + "-" + sectionTo;
        }
    }

    public static class Exam {
        public String type = "";
        public String code = "";
        public String name = "";
        public String time = "";
        public String room = "";
        public String teacher = "";
        public String chief = "";
        public String note = "";
        public String seat = "";
    }

    public static synchronized ScheduleData get(Context ctx) {
        if (sInstance == null) {
            sInstance = load(ctx.getApplicationContext());
        }
        return sInstance;
    }

    /** 丢弃缓存，下次 get() 重新从文件/资源读取（数据更新后用）。 */
    public static synchronized void reset() {
        sInstance = null;
    }

    /**
     * 优先读外部文件，便于换学期/调课时只更新数据、不重新打包。
     * 更新方式（Android 11+ 分区存储，adb 不能直写 /sdcard/Android/data）：
     *   adb push schedule.json /data/local/tmp/schedule.json
     *   adb shell run-as com.schedule.widget cp /data/local/tmp/schedule.json files/schedule.json
     * 读不到就回退到打包进 assets 的那份。
     */
    private static String readExternal(Context ctx) {
        java.io.File[] candidates = new java.io.File[]{
                new java.io.File(ctx.getFilesDir(), "schedule.json"),
                ctx.getExternalFilesDir(null) == null ? null
                        : new java.io.File(ctx.getExternalFilesDir(null), "schedule.json"),
        };
        for (java.io.File f : candidates) {
            if (f == null || !f.isFile() || f.length() < 16) {
                continue;
            }
            try (java.io.InputStream in = new java.io.FileInputStream(f)) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    bo.write(buf, 0, n);
                }
                Log.i(TAG, "使用外部课表: " + f.getAbsolutePath());
                return new String(bo.toByteArray(), "UTF-8");
            } catch (Exception e) {
                Log.w(TAG, "读取失败: " + f, e);
            }
        }
        return null;
    }

    private static String readAsset(Context ctx, String name) {
        try (InputStream in = ctx.getAssets().open(name)) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
            }
            return new String(bo.toByteArray(), "UTF-8");
        } catch (Exception e) {
            Log.e(TAG, "读取 assets 失败: " + name, e);
            return null;
        }
    }

    private static ScheduleData load(Context ctx) {
        ScheduleData d = new ScheduleData();
        String json = readExternal(ctx);
        if (json == null) {
            json = readAsset(ctx, "schedule.json");
        }
        if (json == null) {
            return d;
        }
        try {
            JSONObject o = new JSONObject(json);
            d.term = o.optString("term", "");
            d.totalWeeks = o.optInt("total_weeks", 20);
            d.currentWeekAtFetch = o.optInt("current_week_at_fetch", 1);
            String w1 = o.optString("week1_monday", "");
            if (w1 != null && w1.length() == 10) {
                d.week1Monday = LocalDate.parse(w1);
            }

            JSONArray cs = o.optJSONArray("courses");
            if (cs != null) {
                for (int i = 0; i < cs.length(); i++) {
                    JSONObject c = cs.getJSONObject(i);
                    Course k = new Course();
                    k.code = c.optString("code");
                    k.name = c.optString("name");
                    k.teacher = c.optString("teacher");
                    k.room = c.optString("room");
                    k.group = c.optString("group");
                    k.weeksText = c.optString("weeks_text");
                    k.parity = c.optString("parity");
                    k.day = c.optInt("day");
                    k.sectionFrom = c.optInt("section_from");
                    k.sectionTo = c.optInt("section_to");
                    JSONArray ws = c.optJSONArray("weeks");
                    if (ws != null) {
                        for (int j = 0; j < ws.length(); j++) {
                            k.weeks.add(ws.getInt(j));
                        }
                    }
                    d.courses.add(k);
                }
            }

            JSONArray es = o.optJSONArray("exams");
            if (es != null) {
                for (int i = 0; i < es.length(); i++) {
                    JSONObject e = es.getJSONObject(i);
                    Exam x = new Exam();
                    x.type = e.optString("type");
                    x.code = e.optString("code");
                    x.name = e.optString("name");
                    x.time = e.optString("time");
                    x.room = e.optString("room");
                    x.teacher = e.optString("teacher");
                    x.chief = e.optString("chief");
                    x.note = e.optString("note");
                    x.seat = e.optString("seat");
                    d.exams.add(x);
                }
            }

            JSONArray fs = o.optJSONArray("floating_courses");
            if (fs != null) {
                for (int i = 0; i < fs.length(); i++) {
                    JSONObject f = fs.getJSONObject(i);
                    String t = f.optString("text", "");
                    if (!t.isEmpty()) {
                        d.floating.add(t);
                    }
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "解析 schedule.json 失败", e);
        }
        return d;
    }

    /** 某个星期几、某一周要上的课，按起始节排序。 */
    public List<Course> coursesOn(int day, int week) {
        List<Course> out = new ArrayList<>();
        for (Course c : courses) {
            if (c.day == day && c.inWeek(week)) {
                out.add(c);
            }
        }
        out.sort((a, b) -> Integer.compare(a.sectionFrom, b.sectionFrom));
        return out;
    }
}
