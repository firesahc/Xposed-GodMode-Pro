# GodMode Pro

通过传统 Xposed 接口在用户选定的应用内识别 Android View 窗口，针对指定的 Dialog、PopupWindow 或普通元素建立规则。独立悬浮工具栏提供选择、预览、保存和会话内撤销。

当前分支处于重构开发期，尚未通过真实注入验收。包名为 `com.firesahc.xposed.godmodepro`，与旧版并排安装，独立存储，不读取旧规则。请先在自有测试宿主上验证，避免新旧模块同时启用。

## 本地开发

使用完整的 Git 仓库和标签、JDK 17、Android SDK 36 和 Build Tools 36.0.0。在本机配置 SDK 位置。主应用与独立测试应用不互相依赖。

```powershell
.\gradlew.bat :app:assembleDebug :test-target:assembleDebug
python scripts/verify.py
```

应用的 versionCode 取 HEAD 可达提交数。工作树干净且精确匹配仓内版本标签时使用纯版本号，标签与基线冲突会停止构建。其他情况沿用开发版时间戳命名。

[使用指南](docs/usage.md) · [项目架构](docs/architecture.md) · [设计与验收导航](docs/README.md) · [反馈问题](https://github.com/firesahc/Xposed-GodMode-Pro/issues) · [许可](LICENSE)

继承 Xposed-GodMode 的提交历史及贡献记录。[支持作者](https://www.ifdian.net/a/firesahc)
