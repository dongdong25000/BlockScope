# BlockScope（方块视界）

**Block Search & X-Ray Manager** — Minecraft 1.7.10 / Forge 10.13.4.1614 客户端模组

> **Note:** This mod was generated with GPT and DeepSeek AI.
> **Author:** dongdong250 · **License:** MIT

- Mod ID: `blockscope`
- 版本: `1.0.0`
- 作者: dongdong250
- 许可证: MIT（见 [LICENSE](LICENSE)）
- 运行环境: Minecraft 1.7.10 + Forge 10.13.4.1614（Java 8）
- 侧别: 客户端模组（单人、局域网、Forge 联机；专用服务器可安全加载，不注册任何客户端类）

---

## 功能概览

1. **自动方块数据库**：启动时通过 Forge 注册表自动枚举所有已注册方块（原版、Nevermine 2、Thaumcraft 4 等任意模组），不硬编码任何方块。
2. **中英双语搜索**：同时索引每方块的英文名、中文名、注册名（含 `minecraft:diamond_ore` 全名）、Mod ID、模组名、数字方块 ID，支持大小写不敏感与部分关键字；无论游戏显示语言是中文还是英文，中英文名称都可搜索、可显示。
3. **筛选**：全部 / 已选 / 收藏 / 按模组 / 按名称 / 按注册名。
4. **Metadata 变种管理**：基于 1.7.10 的 `getSubBlocks` 真实枚举每个方块的变种；父级三态勾选（未选 / 部分 / 全选）；无法枚举的变种标注"无法枚举"，不凭空伪造 metadata。
5. **真实预览**：
   - 2D 图标：通过原版 ItemRenderer 渲染真实物品图标；无法取得图标的特殊方块显示明确的"备用预览"标记。
   - 3D 模型：真实方块模型旋转预览，支持鼠标拖拽旋转与自动旋转；特殊方块异常隔离，失败时回退到 2D + "备用预览"标记。
6. **右侧详情面板**：当前名称、英文名、注册名、Mod ID、方块 ID、metadata、选择状态。
7. **现代 GUI**：左侧导航 / 中间虚拟化列表 / 右侧预览+详情；显示图标、模组来源、变种状态、已选与收藏状态；适配常见分辨率。
8. **三种真正独立的透视模式**（详见下文），切换即时生效，首次安装默认不开启任何透视；切换失败时恢复原渲染并写日志。
9. **逐目标设置**（启用、颜色、描边、真实外观、metadata 集合、收藏）与批量操作；收藏与预设、选择互相独立。
10. **快捷添加**：准星拾取（带真实 metadata）、手持物品拾取、重复检测（按方块+metadata，不只按名称）、聊天栏提示、非方块/空手安全。
11. **扫描范围**：默认 64，可调 8–512（滑块 + 数值输入，持久化）；只扫描客户端已加载区块；3D 距离判定；区块加载/卸载与方块变化自动更新；增量分批扫描，缓存复用，退出世界/关闭 GUI/关闭透视时清理缓存，绝不在渲染帧内扫描。
12. **预设管理**：新建、命名、改名、加载、保存、复制、删除、切换；JSON 存放于 `config/BlockScope/profiles/`，人类可读；缺失方块/metadata/未加载模组/损坏文件不会崩溃；保存失败保留旧配置；不覆盖无关文件；至少保留一个预设。
13. **全局设置页**与 **原版控制菜单按键绑定**（位于"方块视界"分类下）。

---

## 按键绑定（选项 → 控制 → 方块视界）

| 按键 | 默认键 | 功能 |
|---|---|---|
| 打开方块视界 GUI | `B` | 打开主界面 |
| 开关透视 | `X` | 开启/关闭当前透视模式 |
| 切换透视模式 | `N` | 在三种模式间循环 |
| 准星拾取方块 | `P` | 将准星指向的方块（含真实 metadata）加入/移出当前预设 |
| 拾取手持方块 | `H` | 将手持物品对应的方块加入/移出当前预设 |

所有按键均可在原版控制菜单中重新绑定。

---

## 三种透视模式

### 模式 A：传统透视（Traditional X-Ray）

- 纯客户端，隐藏非目标地形方块，保持目标方块可见并强制所有面渲染；目标方块不被地形遮挡。
- 实现方式：Coremod（`BlockScopeCorePlugin` / `BlockScopeTransformer`）在客户端用 ASM 注入 3 个最小钩子，运行时由 `XrayRuntimeHooks` 控制：
  1. `RenderBlocks.renderBlockByRenderType`：非目标方块跳过渲染（仅作用于区块构建时的 `ChunkCache` 访问）。
  2. `Block.shouldSideBeRendered`：目标方块强制六面渲染。
  3. `TileEntityRendererDispatcher.renderTileEntity`：隐藏非目标方块实体（箱子等 TESR）。
- 仅影响区块网格重建，不修改世界数据；关闭时立即恢复渲染并只重建已加载区块。
- 专用服务器上不注入任何类；若钩子注入失败会写日志，模式 A 拒绝启动并提示原因，不会伪装可用。

### 模式 B：轮廓高亮（Outline Highlight）

- 世界保持完整不透明，在 `RenderWorldLastEvent` 阶段以 `GL_LINES` 绘制穿墙可见的彩色轮廓框（关闭深度测试、不做离屏渲染）。
- 使用目标方块真实包围盒（`getSelectedBoundingBoxFromPool` / `getCollisionBoundingBoxFromPool`），异常时回退整方块盒。
- 每个目标可单独设置颜色与开关；不重建区块、不修改世界。

### 模式 C：真实外观透视（True View）

- 在 `RenderWorldLastEvent` 阶段直接按真实模型/贴图重新绘制目标方块（`RenderBlocks` + `RenderingRegistry.renderWorldBlock`），穿墙显示真实外观。
- 对于无图标、纯 TESR 或渲染抛异常的特殊方块，自动回退为轮廓高亮并记录错误计数，不伪造外观。
- 不修改世界、不重建区块。

---

## 配置文件

所有文件位于游戏目录 `config/BlockScope/`：

- `settings.json`：全局设置（开关、模式、扫描范围、描边宽度、默认颜色、显示语言词条、OptiFine 兼容开关等）。
- `favorites.json`：收藏列表（与预设、选择状态独立）。
- `profiles/*.json`：预设（方块注册名、metadata 集合、颜色、描边/真实外观开关、扫描范围等），UTF-8 可读 JSON；默认提供一个 `默认配置` 预设。

---

## 构建

```bash
JAVA_TOOL_OPTIONS="-Duser.language=en -Duser.country=US" ./gradlew build --offline
```

产物：

- `build/libs/BlockScope-1.7.10-1.0.0.jar`（正式模组 JAR，含 Coremod 清单）
- `build/libs/BlockScopeTestHarness-1.0.0.jar`（仅测试用，不随模组发布）

---

## 已测试环境与方法

真实启动游戏（非单元测试）验证，测试脚本位于 `dev-test/`：

- `python dev-test/run_phase.py core`：主菜单阶段验证数据库、中英翻译、预设/收藏/选择逻辑、快捷键注册、更新日志等。
- `python dev-test/run_phase.py world`：进入超平坦创造世界，自动布置场景并验证：三种模式真实渲染（含截图与像素对比）、关闭后世界完全恢复、ASM 钩子行为、扫描范围与缓存、区块卸载/重载、准星与手持拾取、GUI 搜索/预览/变种三态/收藏/预设/设置/ESC 关闭等。
- `python dev-test/run_server.py vanilla` / `with_nevermine`：专用服务器加载验证，确认无任何客户端类加载、无 ASM 注入、无报错。

仅以下环境经过实际运行验证：

- Minecraft 1.7.10 + Forge 10.13.4.1614（原版）
- Minecraft 1.7.10 + Forge 10.13.4.1614 + Nevermine 2.5(Fix)

Thaumcraft 4、OptiFine、其他大型整合包未在本机测试，不宣称已验证兼容。

---

## 已知限制

- 1.7.10 方块只能通过 `getSubBlocks` 枚举变种，部分模组（包括 Nevermine 2 与部分原版方块如石头）只暴露单个变种，界面会如实标注"无法枚举"；无法在客户端凭空列出隐藏 metadata。
- 模式 A 依赖注入 `RenderBlocks` / `Block.shouldSideBeRendered` / `TileEntityRendererDispatcher`，若其他核心模组（如 OptiFine）改动这些类导致注入失败，模式 A 会拒绝启动并写入日志，不会伪装工作。
- 模式 C 对无物品图标或纯 TESR 的特殊方块回退为轮廓高亮（带"备用预览"标记），不伪造模型。
- 透视效果依赖客户端已加载区块；未加载区块不会被扫描或显示。
- 第三方模组若未在 `lang/zh_CN.lang` 中提供中文翻译，中文名显示为英文名并如实标识，不编造翻译。
