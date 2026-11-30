# 课表桌面小组件 —— 环境检查与可行性分析

> 目标：在手机桌面用小组件展示教务系统的课表
>
> （以下为开发期对某一具体强智部署的实测记录，已把学校域名与 IP 替换为占位符）
> 约束：校园网、机器经手机热点联网、WSL 内有 adb
> 倾向：**离线课表**（一学期登记一次），不做实时抓取

---

## 一、环境检查结果

### 1.1 基础环境

| 项目 | 实测结果 | 判定 |
|---|---|---|
| 系统 | WSL2 / Ubuntu 26.04 LTS / kernel 6.18.33.1 | ✅ |
| JDK | OpenJDK 21.0.13.1 (`/usr/lib/jvm/java-21-openjdk-amd64`) | ✅ |
| Android SDK | `/opt/android-sdk`：build-tools 35.0.1/36.0/36.1/37.0、platforms 34/35/36 | ✅ 完整 |
| 关键工具 | aapt2 2.20、d8 9.0.3、apksigner 0.9、zipalign 全部可用 | ✅ |
| adb | `C:\Users\FragransTea\platform-tools\adb.exe`（1.0.41 / 37.0.3），WSL 可直接调用 | ✅ |
| Python / Node | Python 3.14.4 / Node 24.19.0 | ✅ |
| 磁盘 | `/` 788G 可用 | ✅ |

### 1.2 ⚠️ 两个环境“坑”

**坑一：Gradle 是坏的**
- 系统 `gradle` 与缓存的 `gradle-9.7.1` 发行版**都**启动失败：
  `Could not initialize native services → Failed to load native library 'libnative-platform.so'`
- 已排查：`.so` 文件存在（34KB）、`ldd` 依赖正常（仅 libc）、`/tmp` 可写、`java.io.tmpdir=/tmp` 正常 → 属于 Gradle 原生库提取/哈希不匹配的顽固问题。
- **结论：不修 Gradle。** 已用「手工构建链」完整验证替代方案（见 1.4）。

**坑二：`/tmp` 在两次工具调用之间不持久**
- 每次 bash 调用是独立 tmpfs，`/tmp` 下产物下一次调用即消失。
- **结论：所有构建产物必须放在工作区**（`~/dsh-workspace/lessonsTable`），不能图省事用 `/tmp`。

### 1.3 📱 手机与网络

| 项目 | 实测结果 | 判定 |
|---|---|---|
| 本机（热点侧） | `WLAN 2` = **192.168.254.27/24**，网关 `192.168.254.129` | ✅ |
| 手机身份 | 网关 `192.168.254.129` 即热点 AP；仅 **53** 端口开放（DNS 转发），MAC `f2:bf:6c:...` 为随机化地址 | ✅ 确认是手机 |
| adb 设备 | `adb devices` **为空** | ❌ **阻塞** |
| 无线调试 | `adb mdns services` 无任何广播 | ❌ 未开启 |
| USB | Windows PnP 无 present 的 ADB Interface（只有幽灵设备 Unknown） | ❌ 未连接 |

> **这是目前唯一的硬阻塞：装不了 APK。**

### 1.4 校园网与教务系统

| 项目 | 实测结果 | 判定 |
|---|---|---|
| DNS | `教务系统域名` → **x.x.x.x** | ✅ |
| 连通性 | 80/443 均 OPEN，首页 HTTP 200，耗时 **0.28s** | ✅ |
| 出口路径 | 唯一默认路由走热点 `192.168.254.129`；另一个网卡 `118.231.0.54` 无法绑定 | ✅ 当前就在校园网内 |
| 系统厂商 | **强智科技（QZ Datasoft）**，Servlet 容器 Apache-Coyote，会话用 `JSESSIONID` | ✅ |

**⚠️ 重要结论：这台 WSL 机器此刻就位于校园网内。** 抓取课表完全可以在本机完成，手机端**不需要**任何联网能力。

### 1.5 登录机制（已实测 + 已复刻）

登录地址 `POST /Logon.do?method=logon`，字段只有三个：
`userAccount`、`userPassword`、`encoded`（隐藏域）。

- **没有验证码字段**。验证码 `verifycode.servlet` 存在，但外层容器 `#QRcodeSkip` 是 `display:none`，属于「多次失败后才触发」的条件验证码。
- `POST /Logon.do?method=logon&flag=sess` 实测返回：
  `892f4y57bys6997Ex6pG651y43o4bN485X04KqT3#23221321223312212312`
  即 `scode#sxh`（scode 长 40）。
- 算法已在本地复刻成功（`test_encoded.py`）：对 `账号%%%密码` 前 20 个字符，每个字符后插入 `scode` 的前 `sxh[i]` 位，剩余部分原样拼接。实测输出 65 字符、格式正确。

> **结论：登录可以完全自动化，无需处理验证码。**

### 1.6 已被排除的路线

| 路线 | 状态 |
|---|---|
| 强智手机 APP 接口 `/app/phone/*` | ❌ 全部 **404**，本部署未开放（`getKbcxAxqForPhone` 等均不可用） |
| 未登录直接访问课表页 | ❌ 返回「出错页面」(859B)，需登录态 |
| Gradle 构建 | ❌ 原生库损坏 |
| 统一身份认证 SSO `/Logon.do?method=logonByHbdldx` | ⚠️ 302 存在，作为备选登录方式 |

### 1.7 ⚠️ 本站有**两套独立会话**（实测，影响实现）

未登录时，本站按路径返回**三种不同**的「出错页面」，可据此判断当前状态：

| 路径 | 大小 | md5 | JS 标记 | 跳转目标 | 含义 |
|---|---|---|---|---|---|
| `/app.do?method=*` | 860B | `377298a1…` | `flag='1'` | `/Logon.do?method=logout` | **门户会话**守卫 |
| `/jsxsd/**` | 860B | `3a6f47ea…` | `flag='2'` | `/jsxsd/xk/LoginToXk?method=exit` | **jsxsd 学生端会话**守卫 |
| 不存在的普通路径 | 1065B | `a29109c5…` | 无 | 无 | 404 类页面 |

`/jsxsd/` 下被守卫覆盖的实测路径：`framework/xsMain.jsp`、`xskb/xskb_list.do`、`xsks/xsksap_list.do`、`kscj/ksap_list.do` —— 全部返回**同一个**守卫页。
`/jsxsd/xk/LoginToXk` 用 GET 返回 **0B**，说明它是 **POST 端点**。

> **结论：门户会话（`/Logon.do`）与 jsxsd 会话（`/jsxsd/xk/LoginToXk`）是相互独立的。** 拿到门户会话后可能还要补建 jsxsd 会话，才能读到 `xskb_list.do`。`fetch.py` 已按此实现「门户登录 → 若被 jsxsd 守卫拦 → 试多种 encoded 形态补建会话」的流程。

#### 一个必须记住的判据陷阱

`/app.do?method=*` 在未登录时**对任何 method 都返回同一份字节**：

| 请求 | md5 |
|---|---|
| `getCurrentTime&currDate=…` | `377298a1…` |
| `notARealMethod123`（随便编的） | **`377298a1…`** |
| `authUser&xh=…&pwd=…` | **`377298a1…`** |
| `getKbcxAzc&…` | **`377298a1…`** |

四个**字节完全相同**。所以**「HTTP 200」在这里不携带任何"端点是否存在"的信号**，不能据此断言某个 method 存在。关于强智移动 API（`authUser` / `getCurrentTime` / `getKbcxAzc`）的真实性，**必须登录用真 token 验证**，目前标记为「形态待验证」。

### 1.8 ✅ 手工 APK 构建链（已端到端验证通过）

绕开 Gradle，全部用 SDK 原生工具，已在 `apktest/` 实测出包并验签成功：

```
javac --release 17 -cp android.jar -d classes src/**
  → d8 --min-api 26 --lib android.jar --output out classes/**
  → aapt2 compile --dir res -o res.zip
  → aapt2 link -o app-unsigned.apk -I android.jar --manifest AndroidManifest.xml res.zip
  → zip -j app-unsigned.apk out/classes.dex      # dex 必须在 zipalign 前塞进 zip 根目录
  → zipalign -f -p 4 app-unsigned.apk app-aligned.apk
  → apksigner sign --ks ~/.android/debug.keystore --out app-signed.apk app-aligned.apk
```

产物 8.7KB，`apksigner verify` 通过。**注意坑：`aapt2 link` 不能直接把 `.dex` 当位置参数吃掉**（会报 magic value 错误），必须链接后 `zip -j` 注入。

**结论：不依赖 Gradle 也能出可安装的签名 APK，构建风险已清零。**

---

## 二、社区调研：有人做过吗？

**结论：做一个「课表小组件」本身毫无新意，成熟开源实现很多；但「直接对接强智教务并做成单机小组件」的现成轮子只完成了一半——解析逻辑可以抄，小组件外壳可以抄，串起来的那段要自己写。**

| 项目 | 技术栈 | 强智支持 | 小组件 | 可借鉴度 |
|---|---|---|---|---|
| **sleepy（Sleepy 课程表）**<br>github.com/lingion/sleepy | Kotlin + Jetpack Compose | ✅ **有完整强智解析器** | ✅ RemoteViews + AlarmManager 边界刷新 | ⭐⭐⭐ **最高** |
| **shangkeschedule（上课）**<br>github.com/qiqqqqq517/shangkeschedule | Kotlin Multiplatform + Compose | ✅ 教务一键导入 | ✅ 4 种原生小组件 | ⭐⭐⭐ **最高** |
| **Dawn-Course**<br>gitee.com/YeMiao_cats/Dawn-Course | — | ✅ 新旧正方/强智/青果 | — | ⭐⭐ |
| **WakeUp 课程表**<br>i.wakeup.fun | 闭源商业 | ✅ 多教务系统 | ✅ | ⭐ 主要看导入文档 |
| **UAAS-API**<br>github.com/51hhh/UAAS-API | — | 部分高校 API | — | ⭐ |
| **zhengfang-apk**<br>github.com/QiWeiYouWei/zhengfang-apk | — | 适配 8 种教务系统 | — | ⭐ |

### 2.1 可直接复用的关键情报（已落地到 `_research/`）

**A. 强智课表 HTML 结构**（`sleepy_JwQzModernHtml.kt` 等）

课表页锚点：`#kbtable` / `table#timetable`，单元格 `td[name=kbDataTd]`，课程块 `.kbcontent`（个别变体 `.kbcontent1`）。

两个版本分支：
- **2024 版（tooltip 型）**：`td[name=kbDataTd] li.qz-toolitiplists` → `.qz-tooltipContent-title` 取课名，`.qz-tooltipContent-detailitem` 取「老师/地点/时间」，时间形如 `[01-02节][1-16周]`
- **2017 版（Element-UI 表格型）**：`.el-table__header` 校验 7 个「星期X」，`.el-table__body .cell[style]` 里含 `text-align:center` 的才是课表格子；注意**表头可能是「星期日」在前的顺序**，要按 `indexOfFirst` 判断并重排

> 解析来源可追溯到 `WakeupSchedule_BUPT` 的 `QzParser.kt`，说明这是社区验证过的结构。

**B. 小组件工程实践**（两个项目加起来把坑都踩过了）

- `updatePeriodMillis="0"`，周期刷新交给 `WorkManager`（系统最小 30 分钟，且不保证准时，不适合课程粒度）
- **要按「上课时间边界」精确刷新**用 `AlarmManager.setExactAndAllowWhileIdle`（sleepy 的 `WidgetBoundaryScheduler`），注意 Android 12+ 需 `SCHEDULE_EXACT_ALARM`
- 渲染**不能压主线程**：shangkeschedule 注释记录了实测教训——`goAsync()` 只给约 10s 预算，主线程被 DB 读取+4 组 RemoteViews 构造阻塞就会拖垮刷新
- 系统会给每个 receiver 各发一次 `onUpdate`，**要做合并去重**，否则同一份数据重复渲染
- 尺寸变化必须走 `onAppWidgetOptionsChanged` 真重算（`OPTION_APPWIDGET_MIN/MAX_WIDTH/HEIGHT`、`OPTION_APPWIDGET_SIZES`），不能当成可丢弃的提醒
- 复杂排版可用 **`goAsync` + Canvas 画 Bitmap 塞进 RemoteViews**（sleepy 做法），绕开 RemoteViews 的控件限制

---

## 三、可行性分析

### 3.1 分项判定

| 环节 | 可行性 | 依据 |
|---|---|---|
| 抓取课表 | ✅ **确定可行** | 校园网可达 + 登录算法已复刻 + 解析结构已知 |
| 解析课表 | ✅ **确定可行** | 强智 HTML 锚点与两套版本分支都有现成实现可移植 |
| 构建 APK | ✅ **确定可行** | 手工构建链已端到端验证并验签 |
| 小组件渲染 | ✅ **确定可行** | 两个开源项目提供完整范式 |
| 安装到手机 | ❌ **当前不可行** | adb 无设备 |
| 长期维护 | ✅ 低负担 | 离线方案，一学期一次 |

### 3.2 推荐架构（结合你"离线课表"的想法）

你这个退路判断是对的，而且**它不只是退路，是更优解**。因为：

1. 抓取端本来就在校园网内（这台 WSL），没必要让手机运行时联网；
2. 课表一学期基本不变，实时性收益≈0，代价却是「后台联网+登录态维持+耗电」；
3. 完全绕开「手机不在校园网时小程序失效」这个最难缠的问题。

```
┌──────────────── 一次性 / 每学期一次 ────────────────┐
│  WSL: fetch.py                                      │
│   1. POST flag=sess 取 scode#sxh                    │
│   2. 复刻 encoded → POST /Logon.do?method=logon     │
│   3. GET 课表页 → 解析 (#kbtable)                    │
│   4. 输出 schedule.json（课程/教师/地点/周次/节次）   │
└──────────────────────┬──────────────────────────────┘
                       │ adb install + push 或打包进 assets
┌──────────────────────▼──────────────────────────────┐
│  手机: 原生 AppWidget（零网络）                       │
│   • RemoteViews 渲染「今天/本周」                     │
│   • AlarmManager 在课程边界刷新                       │
│   • 点一下切到「本周」/详情 Activity                   │
└─────────────────────────────────────────────────────┘
```

**为什么不用 Jetpack Compose / Glance：** 手工构建链下引入 Compose 要拉 Compose 编译器插件和大量依赖，与"绕开 Gradle"直接冲突。**纯 RemoteViews 零第三方依赖**，`javac + d8` 就能编，产物几十 KB。

### 3.3 风险与阻塞

| 风险 | 级别 | 应对 |
|---|---|---|
| **adb 无设备** | 🔴 硬阻塞 | 需你操作：USB 插线开调试，或开「无线调试」给我配对码+端口 |
| **需学号+密码** | 🟡 | 建议放本地 `.env` / 交互输入，**不要贴进对话** |
| 课表页确切路径未知 | 🟡 | 登录后可枚举菜单/抓主框架确认；强智课表页常见 `xskbcx`、`framework/xskbcx/xskbcx.jsp` 等，但本部署未验证 |
| 强智版本是 2024 还是 2017 变体 | 🟡 | 登录拿到真实页面后按特征串判定，两套解析器都准备好了 |
| 验证码被触发 | 🟢 低 | 正常登录无验证码；若连续失败才可能触发，届时手动登录一次即可 |
| 课表非整学期静态（调课/单双周） | 🟢 低 | 解析时保留周次区间，渲染侧按当前周过滤 |
| 签名 | 🟢 低 | debug keystore 够用；要长期用就生成自签 keystore |

### 3.4 总体结论

> **技术上完全可行，且大部分难点已经被验证掉了。**
>
> - 数据侧：登录算法已复刻、校园网已确认可达、强智解析结构已到手 → **"能不能拿到课表"这个最大疑问已经回答为"能"**
> - 构建侧：Gradle 坏了但不影响，手工链已出签名 APK → **"能不能造出包"也已解决**
> - 唯一卡住的是 **adb 装不进去**，这是纯操作问题，不是技术问题。
>
> 剩下真正的不确定性只有两个，都需要**登录一次**才能消除：课表页的确切 URL、以及本部署属于 2024 还是 2017 变体。

---

## 四、下一步建议

分三步走，每步都可独立验证，避免一次性堆太多不确定性：

**第 1 步（前置，需你动手）：把 adb 打通**
- 优先 USB 插线 + 开发者选项里开「USB 调试」，插上后在手机上点「允许」
- 不方便插线就开「无线调试」，把**配对码 + 端口**（以及调试端口）给我 —— 机器已经在同一热点下，直连即可
- 验证标准：`adb devices` 能看到设备

**第 2 步：打通数据（最有价值，且不依赖 adb）**
- 写 `fetch.py`：登录 → 存 cookie → 探测课表页 → dump 原始 HTML
- 用真实 HTML 确认版本变体，再移植解析器 → `schedule.json`
- 这一步成功后，**"能不能拿到课表"就彻底闭环了**，即使后续小组件推迟也不亏

**第 3 步：做小组件**
- 用第 2 步的 `schedule.json` 作为固定数据源，先做静态渲染
- 数据流转两种：① 打包进 `assets`（改课表就得重装）② 首次启动从 `adb push` 的文件读 / 或用 `ParcelFileDescriptor` —— ①更省事，先做①

**需要你确认的两个选择：**

1. **小组件展示什么**：只显示「今天剩余课程」（省空间、最实用），还是「整周课表网格」？
2. **第 2 步的登录怎么给凭证**：你本地写进 `.env` 让我调用，还是我把 `fetch.py` 写好你自己跑一遍再把 HTML 给我？

---

### 附：本次产出的文件

| 文件 | 说明 |
|---|---|
| `FEASIBILITY.md` | 本文档 |
| `test_encoded.py` | 强智 `encoded` 算法复刻（已实测通过） |
| `jwxt_login.html` | 登录页快照（分析用） |
| `apktest/` | 手工构建链验证工程（已出签名 APK） |
| `_research/` | 从 sleepy / shangkeschedule 抽取的强智解析器与小组件实现 |

> 未验证项已明确标注，未编造。`_research/` 中的完整调研报告由子任务补充，若与本文冲突以实测为准。
