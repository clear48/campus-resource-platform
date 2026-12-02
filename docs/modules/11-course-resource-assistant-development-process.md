# 课程资料查找助手开发文档

## 模块目标与范围

课程版基于已具备上传、审核、搜索和下载能力的校园资料平台。课程版新增**自然语言找资料**。学生描述要找的课程或知识点，助手返回最多 3 条已审核资料，展示匹配依据并链接原资料详情。

首版按标题、简介、课程、类型和标签检索，包含问句解析、推荐、空结果处理及故障降级。全文问答、多轮对话、向量库、缓存及专项并发优化留作后续评估。

## 开发任务和验收

| 任务 | 验收条件 |
| --- | --- |
| A 后端推荐接口 | 登录学生可查到已审核匹配资料，每次最多 3 条；无匹配、线索不足、模型不可用均有独立状态 |
| B 前端助手页面 | 首页可进入，访客登录后回到助手；提交后可打开推荐详情，无结果和失败时仍可用普通搜索 |
| C 课堂演示准备 | 使用获准共享的资料，准备可复现问句，记录课堂演示和真实试用结果 |

## 接口、调用链与数据边界

- 新接口为 `POST /api/v1/assistant/recommendations`，JSON 请求体 `{"question":"想复习数据库索引，有相关笔记吗？"}`。详见 [API 契约](../api/api-reference.md#课程资料助手)。
- 权限和参数校验沿用现有 JWT 拦截。问题不能为空，长度最多 240 字符。关键词和课程名长度各最多 100 字符，拒绝 SQL LIKE 通配符及转义符。资料类型沿用公开搜索的枚举校验。
- 后端调用链由 `CourseResourceAssistantController → CourseResourceAssistantService → AssistantModelClient` 解析条件，再由 `SearchServiceImpl → ResourceMapper` 查询资料。
- 后端发给模型固定指令和学生问句。模型返回一个主题词、可选课程及资料类型，不负责筛选资料 ID。推荐标题、ID 和课程来自数据库，推荐理由根据实际筛选条件生成。该理由只反映匹配到的元数据。
- 助手读取现有 `resource` 表，查询固定限制 `status = 1`，详情与下载沿用现有状态检查。没有新增表、迁移或写事务。
- 现有 JWT 会话读取按原逻辑执行，助手查询跳过公开热词统计，无新增 Redis Key。
- `NO_MATCH` 表示检索无结果，`NEEDS_CLARIFICATION` 表示缺少课程或主题线索，`UNAVAILABLE` 表示配置缺失、模型请求失败或模型输出不合约。三种情况均可转到普通搜索。原始问句不进入回退链接，也不进入公开热词。

## 本地启用

按 [项目启动说明](../../README.md#快速启动) 准备 MySQL、Redis、JWT 配置和前端。Windows 演示环境可在仓库根目录启动 DeepSeek Flash 后端。

```powershell
pwsh -NoProfile -File scripts/Start-CourseAssistantLocal.ps1
```

启动脚本使用 DeepSeek 官方端点 `https://api.deepseek.com/chat/completions` 和模型 `deepseek-flash`。已有本机加密凭据时，脚本读取 `%LOCALAPPDATA%/CampusResourcePlatform/deepseek-key.clixml`。其他本地环境启动时会提示隐藏输入。此文件由 Windows DPAPI 加密，仅当前 Windows 用户可在原机器解读。密钥只注入启动后端的进程环境。

访问 DeepSeek 官方端点时，客户端关闭思考模式，请求 JSON 对象，并将 `max_tokens` 设为 192。其他兼容服务可通过 `ASSISTANT_ENDPOINT`、`ASSISTANT_MODEL` 和 `ASSISTANT_API_KEY` 显式配置，使用通用的 `max_completion_tokens` 参数。任一配置缺失时返回 `UNAVAILABLE`。模型服务接收学生问句和固定提示词。[DeepSeek Chat Completions 文档](https://api-docs.deepseek.com/api/create-chat-completion/)

## 演示和课程验收

1. 使用管理员审核一份已获准使用的资料，例如标题为“数据库索引复习笔记”，课程名为“数据库”，类型为“笔记”。准备一份只有待审版本的不同主题资料作可见性检查。
2. 普通账号从首页进入资料助手，提交“想复习数据库的索引，有笔记吗？”，核对推荐依据和详情入口。若是新库，可按 [README 的业务验收](../../README.md#5-准备演示数据并走通业务) 先建好演示数据。
3. 查询一个库里没有的课程主题，确认无结果提示可引导进入普通搜索。取消一项模型配置并重启后端，确认助手提示暂时不可用，普通搜索仍可操作。
4. 课程小组按 4–9 人、至少两个跨职能 Pod 组织，建议分为“体验交付”和“检索质量”两个 Pod。飞书记录负责人、计划和实际完成时间、验收证据、问题及变更决策。邀请同学用可比任务试用普通搜索及助手，记录完成率、找到第一份可用资料的耗时和真实反馈。按实际可取得的项目人时、模型调用用量与费用保留成本证据。

练习答辩时，重点讲清一次需求变更、一次试用结果，以及如何确认推荐对应真实资料。若试用发现常见简称查不到，再按数据决定是否增加课程别名或澄清交互。

## 开发状态与验证

- 已从 `main@3b6b699f` 建立 `codex/course-resource-assistant`，并起草开发文档。
- 任务 A 已实现。后端专项运行 `mvnw.cmd "-Dtest=CourseResourceAssistantControllerTest,AssistantModelClientTest,SearchServiceDatabaseIntegrationTest,SearchServiceImplTest" test`，19 项通过，覆盖登录和输入校验、模型调用及降级、公开资料数量和状态过滤、既有搜索回归。
- 任务 B 已实现。首页入口进入 `/assistant`，会话失效时可重新登录后返回。推荐打开原资料详情，普通搜索入口可随时使用。
- 后端在一次性隔离 MySQL 上运行 `mvnw.cmd clean package -B`，277 项全量测试通过，构建可执行 JAR 成功。模型连接使用本机 HTTP 替身验证，覆盖成功响应、提供方拒绝、正文超时和拒绝重定向。
- 前端运行 `npm.cmd run test:unit -- --maxWorkers=8`，34 个测试文件的 109 个用例通过，覆盖推荐详情、降级状态、登录回跳和原搜索。`npm.cmd run build` 通过。
- 复跑后端全量时，使用隔离测试库，并设置 `MYSQL_TEST_URL`、`MYSQL_TEST_USERNAME` 和 `MYSQL_TEST_PASSWORD`。后端专项使用 H2、MockMvc 和本机模型替身。
- DeepSeek 接入后，后端助手专项 20 项通过。使用本机加密凭据启动真实 DeepSeek 联调，模型将“想复习数据库索引，有相关笔记吗？”解析为“索引／数据库／笔记”，示例检索数据返回 `MATCHED`。这是模型到助手服务的验证，真实课程资料试用及现场彩排按实际情况补充。

## 修改文件记录

| 范围 | 主要入口 |
| --- | --- |
| API 与参数 | `CourseResourceAssistantController`、`AssistantRecommendationRequestDTO`、`AssistantRecommendationsVO` |
| 模型接入与推荐 | `AssistantModelClient`、`CourseResourceAssistantService`、`application.yaml` |
| 公开检索复用 | `SearchService`、`SearchServiceImpl` |
| 网页与请求 | `HomeView.vue`、`CourseResourceAssistantView.vue`、前端路由、`api/assistant.ts` |
| 回归测试 | 助手控制器、模型 HTTP 替身、公开搜索集成测试、助手页面及既有首页和路由测试 |

## 分步骤开发提示词

1. 实现单轮助手 API，接入兼容模型接口，复用已审核资料检索，限制结果数量并补成功、空结果及降级测试。提交建议 `feat(assistant): add course resource recommendation API`。
2. 实现首页入口与找资料页面，接入登录、推荐详情和普通搜索回退，并验证现有首页与搜索行为。提交建议 `feat(frontend): add course resource assistant page`。
3. 更新本模块开发流程文档，同步已完成事项、修改文件、运行步骤、测试结论和试用计划。
