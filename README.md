# 课表桌面小组件

在手机桌面显示「今天的课」，点开看「本周课表（可切周）」+「考试安排」。

面向**强智科技（QZ Datasoft）教务系统**。核心思路是
**PC 端一次性抓取 → 静态 JSON → 小组件只读本地数据**：

- 手机端运行期**不联网**，不需要校园网、不维持登录态、不耗电
- 凭证只存在本地 `.env`，不上传任何服务器
- 换学期只需重新抓一次，不必让 App 常驻后台（定制 launcher 会冻结后台，这也是同类
  课表 App 普遍要求「手动允许后台自启」的原因）

> 本项目在一所高校的强智 R4.5 部署上开发并验证。换学校需要确认页面结构一致，
> 见文末「适用范围与移植」。

## 适用范围与移植

| 环节 | 本项目适配的形态 | 不一致时怎么改 |
|---|---|---|
| 登录 | 旧版 `encoded`：`账号%%%密码`，前 20 字符按 `sxh` 插入 `scode` | 新版强智是 `base64(账号)%%%%%base64(密码)%%%%%base64(空格)`、上限 55 字符 |
| 课表页 | `GET /jsxsd/xskb/xskb_list.do`，含 `#kbtable` | 2024 tooltip 版 / 2017 Element-UI 版需换解析分支 |
| 考试 | `POST /jsxsd/xsks/xsksap_list`（**无 `.do`**），带 `xnxqid` | 从工作台菜单的 `url=` 属性里找真实地址 |
| 当前周 | `GET /jsxsd/framework/xsMain_new.jsp` 里的「第 N 周」 | 也可在 `.env` 手动给 `JWXT_TERM` |

改学校只需在 `.env` 里设 `JWXT_BASE`，代码里没有硬编码任何学校域名。

---

## 一、现在就能用（已装到手机）

App 已安装并验证：`com.schedule.widget`

### 添加桌面小组件

**推荐方式（已适配本机 MagicUI 6.1）：**

1. 打开「**课表**」App
2. 点标题栏右侧的「**添加到桌面**」
3. 系统弹出「添加到主屏幕」对话框（4×4 网格预览 + 今日课表）时，点右下角「**添加**」

> 注意第 3 步：**必须点对话框里的「添加」**，只点 App 里的按钮不会加进去。

这条走的是系统 `requestPinAppWidget()` 流程，绕开了各家 launcher 藏得很深的小工具入口。

> 本机 MagicUI 6.1 的 `com.hihonor.android.launcher` **没有**常规的「长按桌面 → 小工具」
> 入口，但声明了 `CONFIRM_PIN_APPWIDGET`，所以 pin 流程可用。实测已成功添加。

**备用方式：** 长按桌面空白处 / 双指捏合桌面 → 找「小工具 / 窗口小工具」→ 课表 → 今日课表。

大页面**标题里的日期可以点**：选任意一天，对话框标题会实时显示它属于第几周，
确认后直接跳到那一周。

小组件显示今天剩余课程的节次、课名、老师与教室；
**点一下**进入大页面：本周课表 + 左右切周 + 考试安排。
长按小组件可拖动边框调整大小（支持横向和纵向缩放）。

> 小组件刷新：在每节课的开始前 1 分钟、结束后 1 分钟各刷一次，
> 另加 1 小时兜底 + 零点翻页。用 `AlarmManager` 精确闹钟，不靠 `updatePeriodMillis`。

---

## 二、换学期 / 课表变动时怎么更新

三条命令，约 1 分钟：

```bash
cd ~/dsh-workspace/lessonsTable

# 1) 抓取（登录 → 课表 → 当前周 → 考试）
python3 fetch.py

# 2) 解析成 schedule.json
python3 parse.py

# 3) 构建并安装
./build.sh && /opt/android-sdk/platform-tools/adb install -r build/app-signed.apk
```

### 更轻的更新方式（不重新打包，小组件不会掉）

```bash
ADB=/opt/android-sdk/platform-tools/adb
$ADB push schedule.json /data/local/tmp/schedule.json
$ADB shell run-as com.schedule.widget mkdir -p files
$ADB shell run-as com.schedule.widget cp /data/local/tmp/schedule.json files/schedule.json
$ADB shell am force-stop com.schedule.widget
```

然后**打开 App → 点「刷新」**，小组件立刻重推。

> ⚠️ **重装 APK 会让桌面小组件消失**（实测：`resetAppWidgetProviderInfo` 后实例被 launcher 销毁），
> 需要重新「添加到桌面」。所以要改数据优先用上面这条 `push + 刷新` 的路子。
> 另外 launcher 有时会残留旧画面（幽灵），此时桌面显示的其实已不是真实实例，
> 长按移除再重新添加即可。

App 启动时**优先读** `files/schedule.json`，读不到才用打包进 `assets` 的那份。

> 为什么要 `run-as`：Android 11+ 分区存储下 `adb push` 不能直写
> `/sdcard/Android/data/<包名>/`。
>
> **关于 `android:debuggable="true"`**：本项目的 manifest 显式开启了它，唯一目的是让
> 上面的 `run-as` 能在不重装 APK 的前提下写入新数据——因为重装会让 launcher 销毁桌面小组件，
> 每次换课表都要手动重新添加。如果你更看重「发布包不 debuggable」，把它去掉即可，
> 代价是换数据必须重装 APK 并重新添加小组件。

---

## 三、文件说明

| 文件 | 作用 |
|---|---|
| `.env` | 学号/密码（权限 600，已 gitignore） |
| `fetch.py` | 登录 + 抓取原始 HTML 到 `dump/` |
| `parse.py` | 解析 HTML → `schedule.json` |
| `schedule.json` | 小组件的数据源 |
| `build.sh` | 手工构建 APK（javac→d8→aapt2→zipalign→apksigner） |
| `build/app-signed.apk` | 可直接安装的签名包（中间产物由 build.sh 重建） |
| `app/` | Android 工程源码 |
| `dump/` | **运行时自动生成**的抓取页面（含个人信息，已清理；`fetch.py` 会重建） |
| `FEASIBILITY.md` | 环境检查与可行性分析 |
| `调研-手机课表桌面小组件与强智教务对接.md` | 社区同类产品调研报告 |

---

## 四、实现要点（踩过的坑）

**抓取侧**

- 登录用 `POST /Logon.do?method=logon&flag=sess` 取 `scode#sxh`，再复刻登录页 JS 的
  `encoded` 算法（`账号%%%密码`，前 20 字符按 `sxh[i]` 插入 `scode` 片段）。
  **本站登录表单没有验证码字段**，验证码只在连续失败后才可能触发。
- 本站有**两套独立会话**：门户 `/Logon.do` 和 jsxsd `/jsxsd/xk/LoginToXk`。
  未登录时 `/jsxsd/**` 返回的守卫页（`flag='2'`）与 `/app.do/**` 的（`flag='1'`）不同。
- **判据陷阱**：`/app.do?method=*` 未登录时对**任何** method（含编造的假方法）都返回
  同一份 860B 字节，所以「HTTP 200」不能用来判断端点是否存在。
- 真实端点（实测）：
  - 学期理论课表：`GET /jsxsd/xskb/xskb_list.do`
  - 考试安排：`POST /jsxsd/xsks/xsksap_list`（**注意没有 `.do`**，带 `.do` 会返回「系统建设中」）
  - 当前周次：`GET /jsxsd/framework/xsMain_new.jsp`（含「第14周」）

**解析侧**

- 课表容器 `#kbtable`，行标签在 `<th>`（第N大节），7 个 `<td>` 对应周一..周日。
- 每格有配对的两个 div：`kbcontent1`（可见：编号/课名/周次/教室）与
  `kbcontent`（隐藏：多含「老师」「分组名称」）。**取完整字段要以 `kbcontent` 为准。**
- 一格可能塞**多门课**，用 `-----`（≥5 连字符）或 `<hr>` 分隔，必须按分隔线拆段。
  例：能源电力工程师 1-6 周是朱永利、7-12 周是祁在山。
- 第 N 大节 ↔ 第 2N-1 ~ 2N 节。
- **相邻同课合并成连堂**：4 节连上的实验课（如物理实验）在教务页面里是两个相邻单元格，
  照搬会显示成重复两条。解析时按「同一天 + 课名/教师/教室/周次全同 + 节次首尾相接」合并成
  一条（如 `5-8`）。教师或周次不同的课不会被合并（如同一时段两位老师各上一段周次）。

**小组件侧**

- **不要用 Glance**：sleepy 因 OPPO 等定制 launcher 冻结 Glance 的异步 SessionWorker，
  把 5 类小组件整体迁回了同步 RemoteViews。我们用纯 RemoteViews。
- **刷新必须三重保障**（我曾经只做第一层，结果小组件永久卡在某一帧）：
  1. `AlarmManager` 精确闹钟 —— 在上下课边界触发，保证准时
  2. `updatePeriodMillis = 1800000` —— 系统级兜底，即使链条断了至少每 30 分钟刷一次
  3. `BootReceiver` 监听 `BOOT_COMPLETED` / `MY_PACKAGE_REPLACED` —— 重启或应用更新后重新拉起

  `AlarmManager` 的闹钟是**一次性**的，每次触发后必须在 `finally` 里续下一颗；
  一旦某次没续上（渲染抛异常、进程被杀、force-stop、重启），链条就永久断掉，
  小组件会静止在最后一帧——表现为「课都上完了却不灰、换天也不更新」。
- 深度定制 ROM（荣耀/华为/小米等）的省电策略会压制闹钟。需要到系统设置里
  允许本应用「**后台活动 / 自启动**」，否则上面三重保障都可能被掐断。
- **`RemoteViews` 里不能调 `setBackgroundResource`**：它不在允许清单里，抛异常会让**整个**
  `RemoteViews` 应用失败，桌面上只剩静态 XML（卡片和分组标签还在，标题和课程全没了）——很难一眼看出是这个问题。
  需要不同背景就**准备两套行布局**（`widget_row.xml` / `widget_row_done.xml`），按状态选 `R.layout.*`。
- 已下课的课程用「无额外底色」的行布局，直接露出卡片本身深度；这样只有两档深度：
  卡片/边框、正常条目。不要另配一种黑，会多出一档。
- `goAsync()` 只有约 10s 预算，重活别放主线程。
- 动态行数用 `RemoteViews.addView()` 往 LinearLayout 里加，不必上 ListView + Service。

---

## 五、已知限制

- 作息时间表（`WeekUtil.SECTION_TIME`）已按本校实际填入：
  大节开始于 **8:00 / 10:00 / 14:30 / 16:30 / 19:30**，
  每大节 = 45 分钟 + 10 分钟课间 + 45 分钟。该表**仅用于定时刷新**，不影响展示内容。
- 「第几周」由抓取时的当前周 + 日期反推学期第 1 周周一（本次为 `2026-08-31`），
  纯本地计算。若学校中途调整周次，需重新 `fetch.py`（会更新基准）。
- 无课表课程（如「数字逻辑与数字系统设计综合实验 · 分散进行」）单独列在大页面底部。
- 换学期需重新跑一遍抓取（见第二节）。

### 小组件能显示几节课？

一天最多可能 5 个大节，卡片放不下 5 行，所以做了两层处理：

1. **自适应行数**：按小组件当前高度算能放几行（单行课程条约 21dp，固定部分约 58dp），
   上限 4 行。拖动改尺寸会立即重排（`onAppWidgetOptionsChanged`）。
2. **滑动窗口**：默认显示前 N 门；等前面的课上完，窗口自动下滑显示后 N 门。
   例：周一 5 门课时，上午显示前 4，第一节上完自动变成后 4。

> 想让小组件一次看满 4 节，需要它够高（本机拉成 4×4 时够）。
> 若所在桌面页空间不足，launcher 会把高度压小，此时显示行数会相应减少。
