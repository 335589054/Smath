# 视频工程

规格：1920×1080 / 30fps / 900 帧（30.00 秒）

## 分镜

- shot-1：第 0–137 帧，文件 scene-0.tsx（镜头卡 glitch-cycle）
- shot-2：第 138–261 帧，文件 scene-1.tsx（镜头卡 scroll-brake-moves · changelog-scroll-brake）
- shot-3：第 262–385 帧，文件 scene-2.tsx（镜头卡 timeline-travel）
- shot-4：第 386–543 帧，文件 scene-3.tsx（镜头卡 chart-live-moves · oscilloscope-stream）
- shot-5：第 544–667 帧，文件 scene-4.tsx（镜头卡 scroll-brake-moves · brake-reticle-lock）
- shot-6：第 668–790 帧，文件 scene-5.tsx（镜头卡 document-typewriter-reveal）
- shot-7：第 791–899 帧，文件 scene-6.tsx（镜头卡 logo-shrink-wordmark-lockup）

## 分镜表

- shot-1：开场钩子：浅灰网点纸面，√S 图标贴纸 slap 落屏，章节头与标题上浮；画面 48px 网点底上，√S 图标白描边贴纸落地带轻微抖动；左侧章节头「01 起因 / THE FIRST JUMP」；两行粗黑标题 mask 上浮；右下细线；文案 3.0 开工。目标只有一个：把那个该死的滚动跳变修掉。
- shot-2：故障复现：真机长对话截图贴纸向上惯性滑动，越过条目开头时整体瞬移；画面 竖置手机截图（白 10px 描边+投影）居中，列表疾速上滑、纵向拉丝，突然整屏错位跳到上一轮开头；橙色 JUMP 角标 slap 咬合目标行；文案 第 1 次复现：往上一甩，列表瞬移回了上一轮的开头。
- shot-3：100 回合拉锯：版本刻度横向掠过，回合计数滚到 100；画面 横向刻度轴掠过 3.0.1→3.0.9 版本卡贴纸（等距、白描边），右侧 236px Inter 900 计数器从 0 滚到 100，末尾急停；文案 3.0.1 到 3.0.9，九个版本，一百个回合：修一次，跳一次。
- shot-4：双根因定位：两组精确图表分别指出桥失效与补偿顺序错位；画面 左：柱状图贴地为零「HEIGHT 上报 0 条」；右：时间轴两帧错位「补偿在 set 之后」；路径描边生长，橙色标记逐条点亮；文案 真相两层：高度上报被暖池弄丢了；补偿又总在新值落地之后才跑。
- shot-5：修复生效：同一帧内抵消位移，橙色对勾与锁定框咬合；画面 两帧对齐示意：invoke → set 落在同一帧，位移条被抹平；四角括号飞入咬合目标条目，橙色对勾 slap 弹出；文案 先 invoke 再 set，桥跟 WebView 活一辈子——同一帧里，位移被抹平。
- shot-6：成果落地：真机 3.0 首页截图与状态栏指标；画面 √S 图标与真机 3.0 首页截图（白描边贴纸）从斜侧推入居中；右侧三张指标卡：缓存命中 97% / 100 tok/s / 1 轮 1 步，数字滚动定值；文案 3.0.9：滑到哪停在哪。缓存命中 97%，一轮一步，100 tok/s。
- shot-7：品牌定妆：图标收束成 lockup，标语收尾；画面 √S 图标收束落位，字标 SMATH 3.0 逐字滑入，橙色标语与版本号收尾，末帧静止留 0.8s 微动；文案 Smath 3.0 —— 现在，滑动是顺的。

## 音频

（无音频）

## 约定

- 内置素材可用 motion_assets list 查看：builtin/paper.svg、builtin/grain.svg、builtin/grid.svg 可用 staticFile 引用；builtin/whoosh.wav、builtin/impact.wav 可通过 motion_audio add 加入时间轴。素材是 DrawAI 程序生成的通用素材，不是上游原片素材。
- 工程内置 Noto Sans SC、Noto Serif SC 及常用上游字体，场景可按字体名使用；个别字体与上游特定字重可能仍需补充。
- 需要纹理或乐器单音时，先看用户素材和 motion_assets {action:"list",nodeId}，再用 {action:"library",nodeId,query:"纸张"} 或 query:"钢琴" 搜索插件库；{action:"use",nodeId,assetId:id} 导入所选条目。图片用返回的 file 调 staticFile，声音须另用 motion_audio {action:"add",nodeId,file,role:"sfx",at:秒} 放入时间轴；先查看来源和许可，试听确认电平。单音不是完整配乐。
- 插件素材随安装包提供，素材 ID 不是工作区路径。不要猜路径、从其他工程拷贝素材或手写 manifest.json；使用 library 返回的 ID 调 use，失败时报告具体错误。
- 一场景一文件，单文件不超过 120 行；共享元素放 components/。
- 场景组件 default export，签名 ({ shot, anchors, assets, render }) => ReactNode；时间用 useCurrentFrame()，相对本段起点。
- scene-kit/ 是场景层脚手架：det.ts（确定性随机 + Halton 抖动，禁 Math.random）、grow.ts（弹簧/落体/生长曲线闭式解）、look.tsx（SSAA/软阴影/色调映射/颗粒/暗角）。要画质就先看这三件，别在场景里另写一套。
- 累积采样数与快门时长从 render.samples / render.shutter 读，不要写死数字。
- 改完先渲染 3 帧看图（motion_preview），确认后再跑全片（motion_render）。
- 配色主题：custom（颜色/字体从 theme.ts 取，别手写十六进制）。
- 整片风格：粗描边贴纸科普（19-paperclip）—— 施工说明见 STYLE.md，写每一镜之前先读它。
- 时间轴改动只改 timeline.json 的 startFrame / durationFrames，不要改场景文件里的绝对帧号。

## 描述

Smath 3.0 宣传片：AI 与滚动跳变 bug 大战 100 回合，最终在 3.0.9 修好。1920×1080 / 30fps / 30 秒，简约风格（粗描边贴纸科普 19-paperclip）：浅灰网点纸面、白色 10px 描边贴纸、精确图表、大数字、等线字体、唯一强调色 #FF5A36。只用字幕，不要旁白。品牌用 √S 图标 + 项目内真机截图（out/fix-3.0.2-home.png）。

