# 小芽日记

一套中文家庭照护应用的公开示例。Android 用 Kotlin 和 Jetpack Compose 编写。同步服务使用 Node.js 和 SQLite。Windows 提供可选的开机服务和问答组件。

示例使用虚构生日、通用小苗图标、匿名角色和演示日程。应用标识为 `cn.dami.day.sample`。适合先在独立测试环境里试用。作息、餐单和提醒仅供演示，不能据此确定喂养量、用药或治疗。

## 从手机开始

使用 JDK 17 和 Android SDK 36。用 Android Studio 打开根目录，或在项目目录执行以下命令。

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest
```

生成的调试包位于 `app/build/outputs/apk/debug/app-debug.apk`。安装后选「照护甲」或「照护乙」即可离线试用。首页可以记饮食、排泄和睡眠。记录页可核对或更正。照护本提供按月龄查看的内容，家人页可以设置提醒和家庭连接。

- 演示生日是 2025-09-01。可通过 Gradle 属性 `sampleBirthday` 传入其他示例日期，如 `-PsampleBirthday=2025-11-30`。该值会写入应用，切勿提交私人日期或对外发布含有个人资料的包。
- 报时按北京时间。启用通知并按需授权精确提醒、悬浮窗、后台运行。各厂商的电池策略会影响投递。
- 角色分为两位照护者、两位管理者和一位观察者。管理者可以调整计划和预约，观察者只查看记录。每个角色有独立的连接码。

## 同步与测试

`server/` 提供同步、版本冲突处理和备份。`windows/` 提供电脑服务。建议使用含内置 SQLite 模块的 Node.js 24、Go 1.23 或更新版本、Python 3。

```sh
npm ci --prefix windows --ignore-scripts
node --no-warnings --test server/test.mjs server/recovery.test.mjs windows/test.mjs windows/background.test.mjs windows/familylink/console_test.mjs
(cd windows/service && go test -count=1 ./...)
(cd windows/familylink && go test -race -count=1 ./...)
```

这些测试使用临时数据。测试问答通过模拟接口完成，不需要 DeepSeek 密钥。真实 API、系统权限和不同手机厂商的行为需要单独验证。

### 仅使用局域网

在可信局域网中可用 `server/lan.sh` 启动一个带本机证书的示例服务。脚本需要 Bash、OpenSSL 和 Node.js。macOS 可以自动选取 Wi-Fi 地址。其他系统可用环境变量 `DAMI_IP` 指定电脑的局域网 IPv4 地址，并用 `DAMI_DATA` 指定仓库以外的专用目录。请在终端中阅读启动提示。连接码相当于密码，分别给对应使用者。设备断网时先记在本地，重新联网后核对待同步数和冲突。

### Windows 自动启动与外出组件

使用类 Unix 构建环境。在根目录运行 `python3 scripts/package_windows.py`，它会校验固定版本的 Windows Node.js 运行时并打包基础服务。将压缩包完整解压到单独的 Windows 测试机，按随包说明先自检。需要外出接口时，再构建可选组件。

```sh
mkdir -p output
(cd windows/familylink && GOOS=windows GOARCH=amd64 CGO_ENABLED=0 go build -trimpath -ldflags="-s -w" -o ../../output/DamiFamily.exe .)
```

外出连接依赖电脑上的 Tailscale 和 [Funnel](https://tailscale.com/docs/features/tailscale-funnel)。这会开放公网 HTTPS 入口，连接码泄漏会造成越权使用风险。仅在理解公网访问和证书公开记录的影响后，才在专用环境启用。管理页仅供本机访问。使用云端部署示例或基础局域网服务时，Windows 问答组件不会自动接入。

## 可选的 AI 育儿问答

外出组件上的问答默认关闭。管理员在本机管理页设置独立的 DeepSeek API 密钥并明确确认后，程序发送一条模拟问题。验证成功后用 Windows DPAPI 保护密钥，保存到权限受限的本机目录。请勿在源码、APK、提交记录或聊天窗口中填写密钥。泄漏时请直接到供应商控制台撤销。

- 手机点「照护本 → 问育儿老师」，选问题或自己写。明确发送后，使用已配对的外出连接验证身份。模型端只收到统一的系统说明、已满月数和当次问题。手机不自动附加出生日期、家庭码、照片、记录和其他对话。
- 输入内容可能含隐私。请勿填写身份资料。客户端和服务会检查部分常见的敏感文本和高风险情况，规则不能覆盖所有表达。紧急情况请直接求助，疾病和用药问题请咨询专业人员。
- 回答以短句和操作步骤呈现，支持本机离线语音。问答不能写账本或更改闹钟。断网时不会自动重发提问。
- 所有已授权角色共用一份 API 额度。管理页验证和正式提问都可能产生费用。内置的请求限额在服务重启后重新计数。请阅读 [计价说明](https://api-docs.deepseek.com/zh-cn/quick_start/pricing) 和 [开放平台隐私政策](https://cdn.deepseek.com/policies/zh-CN/deepseek-open-platform-privacy-policy.html)。

## 发布前

保持演示环境与真实环境分离。不要提交签名、配置、连接码、截图、日志、数据库或备份。可用 `python3 scripts/check_public.py` 检查暂存快照。自动检查不能代替逐项审阅。
