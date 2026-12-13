# Smath 3.2.0

## 文件 Agent（沙盒文件读写）

在「设置 → 特殊 Agent」新增 **文件 Agent**：开启后，模型可以在受控沙盒目录内主动列出、读取、创建、覆盖、追加与局部修改 UTF-8 文本文件，无法访问沙盒以外的位置。

- **默认与自定义沙盒**：默认沙盒为共享存储 `Documents/Smath`；可在设置页手动输入绝对路径、通过系统文件夹选择器（`OpenDocumentTree`）选择本机存储目录、一键恢复默认沙盒，或点击「打开文件夹」直接跳转到系统/第三方文件管理器查看内容。
- **权限申请与状态刷新**：
  - Android 11+：引导授予「所有文件访问权限」（`MANAGE_EXTERNAL_STORAGE`）。
  - Android 10 及以下：申请读写共享存储运行时权限（`READ_EXTERNAL_STORAGE` / `WRITE_EXTERNAL_STORAGE`）。
  - 设置页监听 `ON_RESUME`，从系统授权页返回后自动刷新权限状态与开关。
- **四个原生工具**：
  - `smath_fs_list`：列出目录与文件大小（支持递归）。
  - `smath_fs_read`：读取 UTF-8 文本文件（支持 `start_line` / `max_lines` 分段，自动拦截二进制文件及超限单行/大文件）。
  - `smath_fs_write`：新建、覆盖或追加写入文件（自动创建缺失父目录）。
  - `smath_fs_edit`：基于精确匹配 `old_text` → `new_text` 局部修改文件，默认要求唯一匹配并保留原换行符。
- **沙盒安全校验**：通过 `SandboxFiles.resolveInside` 进行规范路径检查，拒绝 `..`、符号链接逃逸和沙盒外绝对路径；每次操作前复核运行时权限与目录可读性。

## 版本

- `versionCode` 31，`versionName` 3.2.0。
- 保留 3.1.0 的可调对话字号（80%–160%）及 3.0.9 常驻 JS 桥、`ChatScrollPane` 滚动实现。
