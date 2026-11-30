# 发布到 GitHub 前的说明

## 一、已被 .gitignore 排除的内容（务必保持排除）

| 路径 | 为什么不能提交 |
|---|---|
| `.env` | 学号 + 密码 |
| `schedule.json` | 真实课表：课程、**教师姓名**、教室、考试时间地点、学期 |
| `app/assets/schedule.json` | 同上，构建时由 `build.sh` 从 `schedule.json` 拷入 |
| `build/` 与 `*.apk` | 打好的 APK 里 assets 烘焙了真实课表；且构建产物本不该入库 |
| `dump/` | 抓取的原始教务页面，含账号关联信息 |
| `调研-手机课表桌面小组件与强智教务对接.md` | 内含 GPL-3.0 项目的代码片段，与 MIT 冲突 |
| `*.keystore` / `*.jks` | 签名密钥 |

验证方式（仓库内执行）：

```bash
git ls-files | grep -E '(^\.env$|schedule\.json|\.apk$)' && echo "有敏感文件！" || echo "干净"
```

## 二、许可证说明

本项目代码为**原创**（按抓包得到的页面结构独立实现），采用 **MIT**。

调研阶段阅读过以下项目，**只借鉴了事实与架构决策，未复制任何代码**：

| 项目 | 许可证 | 借鉴了什么 |
|---|---|---|
| [sleepy](https://github.com/lingion/sleepy) | GPL-3.0 | 「Glance 在定制 launcher 上会被冻结，故用 RemoteViews」这一结论 |
| [shangkeschedule](https://github.com/qiqqqqq517/shangkeschedule) | Apache-2.0 | 边界闹钟刷新、`goAsync` 10s 预算等小组件工程经验 |
| [Dawn-Course](https://gitee.com/YeMiao_cats/Dawn-Course) | GPL-3.0 | 强智移动 API 的形态（未在本项目使用） |
| [zhengfang-apk](https://github.com/QiWeiYouWei/zhengfang-apk) | GPL-3.0 | `encoded` 存在新旧两代这一事实 |
| [WakeUp 课程表](https://i.wakeup.fun) | 闭源 | 导入文档中「需手动放行后台」的痛点 |

> 事实性信息（URL、HTML 选择器、属性名、算法形态）不受著作权保护，因此 MIT 可用。
> 但**不要**把上述项目的源码或大段摘录贴进本仓库或文档。

## 三、提交前待确认

1. **`LICENSE` 里的 `<YOUR NAME>`** 需替换为真实署名。
2. **`app/AndroidManifest.xml` 的 `android:debuggable="true"`**
   是「换数据时用 `adb shell run-as` 写入」所必需的，但公开发布时属于弱化项。
   三种选择：
   - 保留 + 在 README 说明用途（本仓库现状）
   - 去掉，换数据改为重装 APK（小组件会掉，需重新添加）
   - 用 Gradle/productFlavor 区分 debug/release 两套

3. ~~**学校相关标识**~~ —— **已处理**：包名改为通用的 `com.schedule.widget`，
   `fetch.py` 不再硬编码域名（由 `.env` 提供），`.env.example` 与 `FEASIBILITY.md`
   中的学校域名与 IP 均已替换为占位符。

4. **调研报告**：如要一并发布，需先删掉其中的 GPL 代码块，只保留结论与链接。

## 四、免责与使用边界

建议在 README 里保留这段：

> 本工具仅用于**抓取使用者本人的**教务数据，凭证只保存在本地 `.env`，
> 不上传任何服务器。请勿用于他人账号，并自行确认符合所在学校的信息系统使用规定。
> 教务系统页面结构或加密方式变更时脚本可能失效，需自行修正。

## 五、移植门槛（写进 README 很有必要）

- 本项目针对**旧版强智**登录（`encoded = 账号%%%密码`，前 20 字符按 `sxh` 插入 `scode`）。
  新版强智是 `base64(账号)%%%%%base64(密码)%%%%%base64(空格)`、上限 55 字符，需改用另一套算法。
- 课表页需含 `#kbtable`（经典变体）。部分学校是 2024 tooltip 版或 2017 Element-UI 版，
  解析器需相应调整。
- 考试安排的查询 URL 形如 `/jsxsd/xsks/xsksap_list`（**无 `.do`**），且必须 **POST** 带学期参数。

## 六、首次发布

```bash
git add -A
git commit -m "课表桌面小组件：强智教务一次性抓取 + 本地静态数据 + 原生 RemoteViews"
git branch -M main
git remote add origin git@github.com:<你的用户名>/<仓库名>.git
git push -u origin main
```

推送后再跑一次第一节的验证命令，确认没有敏感文件混入。
