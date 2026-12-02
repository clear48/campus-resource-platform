# 校园资料共享与检索平台 RESTful API 文档

## 1. 文档说明

本文基于 `docs/01-requirements.md`、`docs/02-business-flow.md` 和 `docs/database/database-design.md` 设计 RESTful API。

接口设计重点突出以下非 CRUD 能力：

- 资料上传后进入审核状态流转，不直接发布。
- 文件上传前支持 MD5 去重检查。
- 管理员审核通过、审核拒绝、下架资料都生成审核记录。
- 普通搜索接口只能搜索审核通过的资料。
- 搜索关键词写入 Redis 热门搜索词排行榜。
- 下载接口需要登录、限流、记录下载行为，并通过 Redis 统计下载次数。
- 收藏接口需要防止重复收藏，并更新资料热度分数。
- 热门资料排行和热门搜索词优先从 Redis 获取。

## 2. 通用约定

### 2.1 基础路径

```text
/api/v1
```

### 2.2 请求头

| 请求头 | 是否必填 | 说明 |
| --- | --- | --- |
| `Authorization` | 登录接口之外按需必填 | JWT，格式：`Bearer {token}` |
| `Content-Type` | 是 | JSON 接口使用 `application/json`，上传接口使用 `multipart/form-data` |

### 2.3 统一响应结构

成功响应：

```json
{
  "code": 0,
  "message": "success",
  "data": {},
  "traceId": "b1c2d3e4"
}
```

失败响应：

```json
{
  "code": 40001,
  "message": "参数不合法",
  "data": null,
  "traceId": "b1c2d3e4"
}
```

### 2.4 分页响应结构

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "records": [],
    "pageNo": 1,
    "pageSize": 10,
    "total": 100,
    "pages": 10
  },
  "traceId": "b1c2d3e4"
}
```

### 2.5 通用错误码

| 错误码 | 标识 | 说明 |
| --- | --- | --- |
| `0` | `SUCCESS` | 请求成功 |
| `40001` | `PARAM_ERROR` | 请求参数错误 |
| `40002` | `DATA_DUPLICATE` | 数据重复 |
| `40101` | `UNAUTHORIZED` | 未登录或 Token 无效 |
| `40102` | `TOKEN_BLACKLISTED` | Token 已失效 |
| `40103` | `TOKEN_EXPIRED` | Access Token 到期，唯一可触发自动刷新的错误 |
| `40104` | `REFRESH_TOKEN_INVALID` | Refresh 凭据无效、过期或重放 |
| `40105` | `SESSION_REVOKED` | 登录会话已失效，不得刷新 |
| `40301` | `FORBIDDEN` | 无权限访问 |
| `40401` | `RESOURCE_NOT_FOUND` | 资源不存在 |
| `40901` | `RESOURCE_STATUS_INVALID` | 资料状态不允许当前操作 |
| `40902` | `FAVORITE_DUPLICATE` | 重复收藏，接口通常按幂等成功处理 |
| `41301` | `FILE_TOO_LARGE` | 文件过大 |
| `41501` | `FILE_TYPE_NOT_ALLOWED` | 文件类型不允许 |
| `42901` | `RATE_LIMITED` | 请求过于频繁 |
| `50301` | `FILE_TEMPORARILY_UNAVAILABLE` | 文件异常或正在自动恢复，请稍后重试 |
| `50701` | `STORAGE_INSUFFICIENT` | 上传存储可用空间低于安全水位 |
| `50001` | `SERVER_ERROR` | 服务端异常 |

### 2.6 枚举约定

用户角色：

| 值 | 含义 |
| --- | --- |
| `1` | 学生 |
| `2` | 管理员 |

资料状态：

| 值 | 标识 | 含义 |
| --- | --- | --- |
| `0` | `PENDING_REVIEW` | 待审核 |
| `1` | `APPROVED` | 审核通过 |
| `2` | `REJECTED` | 审核拒绝 |
| `3` | `OFFLINE` | 已下架 |
| `4` | `DELETED` | 已删除 |

资料类型：

| 值 | 含义 |
| --- | --- |
| `1` | 课件 |
| `2` | 笔记 |
| `3` | 真题 |
| `4` | 实验报告 |
| `5` | 课程设计 |
| `99` | 其他 |

### 2.7 健康检查

| 方法与 URL | 含义 | 成功 | 失败 |
| --- | --- | --- | --- |
| `GET /api/v1/health` | liveness，只表示应用进程可响应 | HTTP 200，`status=UP` | 进程不可用时由容器判定失败 |
| `GET /api/v1/health/readiness` | readiness，检查 MySQL、Redis、上传目录写探针和磁盘保留水位 | HTTP 200，各组件为 `UP` | HTTP 503，失败组件为 `DOWN` |

两个接口均无需登录。readiness 只返回组件状态，不返回数据库地址、上传路径或异常详情。

## 3. 用户认证模块

### 3.1 用户注册

| 项目 | 内容 |
| --- | --- |
| 接口名称 | 用户注册 |
| 请求方法 | `POST` |
| URL | `/api/v1/auth/register` |
| 是否需要登录 | 否 |
| 权限要求 | 无 |

请求参数：

| 参数 | 类型 | 是否必填 | 说明 |
| --- | --- | --- | --- |
| `username` | string | 是 | 登录账号，建议使用学号 |
| `password` | string | 是 | 密码，后端加密存储 |
| `nickname` | string | 是 | 昵称或姓名 |
| `email` | string | 否 | 邮箱 |
| `phone` | string | 否 | 手机号 |

参数校验规则：

| 参数 | 规则 |
| --- | --- |
| `username` | 非空，最大 50 个字符 |
| `password` | 非空，长度 8 到 50 个字符 |
| `nickname` | 非空，最大 50 个字符 |
| `email` | 可空，必须符合邮箱格式，最大 100 个字符 |
| `phone` | 可空，必须符合中国大陆手机号格式 |

请求示例 JSON：

```json
{
  "username": "20260001",
  "password": "Passw0rd123",
  "nickname": "张三",
  "email": "zhangsan@example.com",
  "phone": "13800000000"
}
```

响应示例 JSON：

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "userId": 10001,
    "username": "20260001",
    "nickname": "张三",
    "email": "zhangsan@example.com",
    "role": 1,
    "status": 1
  },
  "traceId": "a1000001"
}
```

可能的错误码：

| 错误码 | 说明 |
| --- | --- |
| `40001` | 用户名、密码或邮箱格式不合法 |
| `40002` | 用户名、邮箱或手机号已存在 |
| `50001` | 注册失败 |

### 3.2 用户登录

| 项目 | 内容 |
| --- | --- |
| 接口名称 | 用户登录 |
| 请求方法 | `POST` |
| URL | `/api/v1/auth/login` |
| 是否需要登录 | 否 |
| 权限要求 | 无 |

请求参数：

| 参数 | 类型 | 是否必填 | 说明 |
| --- | --- | --- | --- |
| `username` | string | 是 | 登录账号 |
| `password` | string | 是 | 登录密码 |

请求示例 JSON：

```json
{
  "username": "20260001",
  "password": "Passw0rd123"
}
```

响应示例 JSON：

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "accessToken": "eyJhbGciOiJIUzI1NiJ9.xxx",
    "tokenType": "Bearer",
    "expiresIn": 900,
    "refreshToken": "<刷新凭据>",
    "refreshExpiresIn": 604800,
    "user": {
      "userId": 10001,
      "username": "20260001",
      "nickname": "张三",
      "email": "zhangsan@example.com",
      "status": 1,
      "role": 1
    }
  },
  "traceId": "a1000002"
}
```

可能的错误码：

| 错误码 | 说明 |
| --- | --- |
| `40001` | 账号或密码为空 |
| `40101` | 账号或密码错误 |
| `40301` | 用户已被禁用 |
| `42901` | 登录尝试过于频繁，当前代码暂未实现 |
| `50001` | 数据库操作或 Redis 会话创建失败 |

### 3.3 用户退出登录

- 方法与路径：`POST /api/v1/auth/logout`。
- 认证：JSON body `{"refreshToken":"<刷新凭据>"}`；Access 已过期仍可退出。旧客户端可不传 body，仅携带有效 `Authorization: Bearer <Access>`，由 Service 自行认证。
- 权限：持有本次登录的合法凭据，无角色限制。
- 成功响应：`{"code":0,"message":"success","data":null}`。
- 错误：40001 参数错误；40101 缺少或无效 Bearer；40103 Bearer 已过期；40104 Refresh格式非法或在现存sid中摘要不匹配；50001 Redis 异常。
- 行为：Refresh 退出删除会话，后续鉴权按验签/过期→黑名单→sid顺序拒绝；旧 Bearer 退出还写 jti 黑名单。格式合法且sid已不存在时幂等成功，不再核验secret。body存在时refreshToken必填非空且最大128字符；`{}`返回40001，不回退Bearer。

### 3.4 获取当前用户信息

| 项目 | 内容 |
| --- | --- |
| 接口名称 | 获取当前用户信息 |
| 请求方法 | `GET` |
| URL | `/api/v1/users/me` |
| 是否需要登录 | 是 |
| 权限要求 | 学生或管理员 |

请求参数：

| 参数 | 类型 | 是否必填 | 说明 |
| --- | --- | --- | --- |
| 无 | - | - | 无 |

请求示例 JSON：

```json
{}
```

响应示例 JSON：

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "userId": 10001,
    "username": "20260001",
    "nickname": "张三",
    "email": "zhangsan@example.com",
    "role": 1,
    "status": 1
  },
  "traceId": "a1000004"
}
```

可能的错误码：

| 错误码 | 说明 |
| --- | --- |
| `40101` | 未登录或 Token 无效 |
| `40102` | Token 已失效 |
| `40103` | Access 已过期，可按刷新协议恢复后重试一次 |
| `40105` | sid 会话不存在或用户归属不匹配 |
| `40401` | 用户不存在 |
| `40301` | 用户已被禁用 |
| `50001` | 数据库查询或 Redis 鉴权失败，不降级放行 |

### 3.5 刷新登录凭据

| 项目 | 内容 |
| --- | --- |
| 请求方法与URL | `POST /api/v1/auth/refresh` |
| 认证 | Refresh 自行认证，不要求有效 Access，不走统一 Access 拦截 |
| 请求字段 | `refreshToken`：string，必填、非空、最大128字符 |
| 权限 | 持有当前有效 Refresh，无角色限制 |
| 成功 | HTTP 200 / code=0，完整 data 与登录相同：accessToken、tokenType、expiresIn、user、refreshToken、refreshExpiresIn |
| 失败 | 400/40001参数；401/40104无效、过期、已用重放、会话超轮换上限；500/50001外部服务异常 |

请求示意：

```json
{"refreshToken":"<当前刷新凭据>"}
```

刷新前 inspect 当前摘要，再查 MySQL 最新账号状态/角色（不可用账号撤销并返回40104）；数据库失败不消耗凭据。Lua CAS 保证只使用一次，轮换不延长登录起七天期限；Access 期限也不能越过会话剩余时间。旧无sid Access无法换取Refresh，需重新登录。

客户端必须同时保存本次返回的 Access 和 Refresh，替换旧凭据，不能反复使用旧 Refresh：已知旧摘要重放会删除整个会话；随机猜测不会撤销合法会话。前端仅在业务40103时刷新并最多重放一次，认证接口自身不得递归刷新。完整响应与生命周期见 [认证指南](../modules/01-auth-token-lifecycle.md)。

## 4. 资料模块

本节已按当前 `ResourceController`、`ResourceServiceImpl`、DTO/VO 和测试结果同步。资料模块首版只实现资料创建、公开详情、我的上传列表，不包含审核、搜索、下载、收藏和排行榜能力。

### 4.1 获取公开资料详情

| 项目 | 内容 |
| --- | --- |
| 接口名称 | 获取公开资料详情 |
| 请求方法 | `GET` |
| URL | `/api/v1/resources/{resourceId}` |
| 是否需要登录 | 否 |
| 权限要求 | 无，仅返回 `APPROVED` 资料 |

请求参数：

| 参数 | 类型 | 是否必填 | 说明 |
| --- | --- | --- | --- |
| `resourceId` | long | 是 | 路径参数，资料 ID |

请求示例：

```http
GET /api/v1/resources/20001
```

响应示例 JSON：

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "resourceId": 20001,
    "title": "数据结构期末复习提纲",
    "description": "覆盖排序、树、图等重点内容",
    "categoryId": 10,
    "categoryName": "计算机基础",
    "courseName": "数据结构",
    "resourceType": 2,
    "tags": ["数据结构", "复习", "期末"],
    "status": 1,
    "downloadCount": 128,
    "favoriteCount": 35,
    "hotScore": 745.0,
    "createdAt": "2026-07-02T10:00:00",
    "favorited": null
  },
  "traceId": "r2000001"
}
```

实现说明：

- 该接口在 `WebMvcConfig` 中通过 `/api/v1/resources/*` 匿名放行。
- Service 层校验 ID 后通过 `getOrLoad` 先读 `crp:cache:resource:detail:{resourceId}`；首次命中不加锁。miss 最多等待约 2 秒获取 `crp:lock:cache:resource:detail:{resourceId}`，只有持锁线程会二次检查、回源并回填，竞争或 Redisson 故障路径只回源不回填。
- 缓存值是 `ResourceDetailVO` 公共 JSON 快照，TTL 为 30 分钟 + 随机 0-5 分钟；不缓存 Entity，也不缓存不存在或不可见资料。
- 缓存中的 `resourceId`、公开状态和用户态字段会被校验；坏 JSON 或污染值会删除后回源。审核通过、拒绝、下架提交后通过 `invalidate()` 持锁 DELETE 缓存 Key（与回填互斥，锁超时降级直接删除），详情缓存失效先于排行榜派生更新。
- 当前不返回下载地址，也不返回 `file_info.storage_path`、`stored_name` 等内部存储字段。
- `favorited` 属于当前用户状态，公开详情共享缓存和当前匿名响应固定返回 `null`；收藏状态请使用登录接口 `/api/v1/resources/{resourceId}/favorite-status` 查询。
- Redis 读写、删除或延迟调度失败只记录告警并降级 MySQL，不改变下列参数、存在性和可见性错误码。
- `invalidate()` 与 `getOrLoad()` 使用同一把 Redisson 每资料锁保证有序；锁超时（2秒）或 Redisson 不可用时降级为直接 DELETE，Redis 删除失败仅告警，依赖 TTL（30~35分钟）兜底。

可能的错误码：

| 错误码 | 说明 |
| --- | --- |
| `40401` | 资料不存在 |
| `40001` | `resourceId` 不合法 |
| `40901` | 资料未审核通过、已下架或已删除 |

### 4.2 获取我的上传资料

| 项目 | 内容 |
| --- | --- |
| 接口名称 | 获取我的上传资料 |
| 请求方法 | `GET` |
| URL | `/api/v1/users/me/resources` |
| 是否需要登录 | 是 |
| 权限要求 | 学生或管理员 |

请求参数：

| 参数 | 类型 | 是否必填 | 说明 |
| --- | --- | --- | --- |
| `status` | int | 否 | 资料状态：0 待审核，1 通过，2 拒绝，3 下架，4 已删除 |
| `pageNo` | int | 否 | 页码，默认 1 |
| `pageSize` | int | 否 | 每页数量，默认 10 |

请求示例：

```http
GET /api/v1/users/me/resources?status=0&pageNo=1&pageSize=10
```

响应示例 JSON：

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "records": [
      {
        "resourceId": 20002,
        "title": "操作系统实验报告模板",
        "courseName": "操作系统",
        "status": 0,
        "rejectReason": null,
        "offlineReason": null,
        "createdAt": "2026-07-02T10:30:00"
      }
    ],
    "pageNo": 1,
    "pageSize": 10,
    "total": 1,
    "pages": 1
  },
  "traceId": "r2000002"
}
```

可能的错误码：

| 错误码 | 说明 |
| --- | --- |
| `40101` | 未登录 |
| `40001` | 分页参数或状态参数错误 |

### 4.3 创建资料

| 项目 | 内容 |
| --- | --- |
| 接口名称 | 创建资料 |
| 请求方法 | `POST` |
| URL | `/api/v1/resources` |
| 是否需要登录 | 是 |
| 权限要求 | 学生或管理员 |

说明：文件上传模块当前只负责生成 `fileId`，本接口负责把已上传文件转换为业务资料记录。新资料默认进入 `PENDING_REVIEW` 状态，等待管理员审核。

请求参数：

| 参数 | 类型 | 是否必填 | 说明 |
| --- | --- | --- | --- |
| `fileId` | long | 是 | 已上传成功的文件 ID |
| `title` | string | 是 | 资料标题 |
| `description` | string | 否 | 资料简介 |
| `categoryId` | long | 是 | 分类 ID，必须是启用分类 |
| `courseName` | string | 是 | 课程名称 |
| `resourceType` | int | 是 | 资料类型：1课件 2笔记 3真题 4实验报告 5课程设计 99其他 |
| `tags` | array | 否 | 标签列表，首版可转换为逗号分隔字符串存储 |

请求示例 JSON：

```json
{
  "fileId": 30001,
  "title": "数据结构期末复习提纲",
  "description": "覆盖排序、树、图等重点内容",
  "categoryId": 10,
  "courseName": "数据结构",
  "resourceType": 2,
  "tags": ["数据结构", "复习", "期末"]
}
```

响应示例 JSON：

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "resourceId": 20001,
    "fileId": 30001,
    "status": 0,
    "statusName": "PENDING_REVIEW",
    "message": "资料已创建，等待管理员审核"
  },
  "traceId": "r2000004"
}
```

可能的错误码：

| 错误码 | 说明 |
| --- | --- |
| `40101` | 未登录 |
| `40001` | 资料标题、课程、分类、类型或标签参数错误 |
| `40002` | 同一用户已提交相同待审核或已通过资料 |
| `40401` | 文件不存在、文件已删除、分类不存在或分类已禁用 |

实现说明：

- 上传者来自 JWT 拦截器写入的 `UserContextHolder`，不接受前端传入 `uploaderId`。
- 创建资料前会校验 `file_info.status = 1` 和 `category.status = 1`。
- 标签在 Service 层去空白、去重、保序后以逗号分隔字符串写入 `resource.tags`。
- 当前不修改 `file_info.ref_count`，物理文件复用语义仍由文件上传模块维护。

### 4.4 获取分类列表

| 项目 | 内容 |
| --- | --- |
| 接口名称 | 获取分类列表 |
| 请求方法 | `GET` |
| URL | `/api/v1/categories` |
| 是否需要登录 | 否 |
| 权限要求 | 无 |

请求参数：

| 参数 | 类型 | 是否必填 | 说明 |
| --- | --- | --- | --- |
| `parentId` | long | 否 | 父分类 ID，默认 `0`，查询一级分类；不能小于 `0` |

请求示例：

```http
GET /api/v1/categories?parentId=0
```

响应示例 JSON：

```json
{
  "code": 0,
  "message": "success",
  "data": [
    {
      "categoryId": 10,
      "parentId": 0,
      "categoryName": "计算机基础",
      "description": "计算机公共基础课程资料",
      "sortOrder": 1
    }
  ],
  "traceId": "r2000003"
}
```

实现说明：

- 当前代码仅查询启用分类，不返回禁用分类。
- MyBatis 查询条件固定为 `parent_id = #{parentId}` 和 `status = 1`。
- 排序规则固定为 `sort_order ASC, id ASC`。
- 该接口已在 `WebMvcConfig` 中排除 JWT 拦截，可在上传前未登录场景下使用。
- 响应数据使用 `CategoryVO`，不会直接返回 `Category` Entity。

可能的错误码：

| 错误码 | 说明 |
| --- | --- |
| `40001` | `parentId` 参数格式错误或小于 `0` |

## 5. 文件上传模块

### 5.1 文件 MD5 去重检查

| 项目 | 内容 |
| --- | --- |
| 接口名称 | 文件 MD5 去重检查 |
| 请求方法 | `GET` |
| URL | `/api/v1/files/check` |
| 是否需要登录 | 是 |
| 权限要求 | 学生或管理员 |

说明：前端可在上传前计算文件 MD5，并用 `fileMd5 + fileSize` 判断当前用户是否可秒传。即使全局存在相同物理文件，未通过真实上传获得授权的用户也只会收到 `secondUpload=false` 和 `fileId=null`，避免通过哈希探测或复用他人文件。

请求参数：

| 参数 | 类型 | 是否必填 | 说明 |
| --- | --- | --- | --- |
| `fileMd5` | string | 是 | 文件 MD5，32 位十六进制 |
| `fileSize` | long | 是 | 文件大小，单位字节，不能小于 0 |

请求示例：

```http
GET /api/v1/files/check?fileMd5=5d41402abc4b2a76b9719d911017c592&fileSize=1048576
```

响应示例 JSON：

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "secondUpload": true,
    "fileId": 30001
  },
  "traceId": "f3000001"
}
```

可能的错误码：

| 错误码 | 说明 |
| --- | --- |
| `40101` | 未登录 |
| `40001` | MD5 或文件大小不合法 |

### 5.2 上传文件

| 项目 | 内容 |
| --- | --- |
| 接口名称 | 上传文件 |
| 请求方法 | `POST` |
| URL | `/api/v1/files` |
| 是否需要登录 | 是 |
| 权限要求 | 学生或管理员 |

说明：该接口只保存物理文件并返回 `fileId`，不创建 `resource` 资料记录。若实际上传内容命中全局去重，服务端在同一数据库事务中增加引用次数并授予当前用户该 `fileId` 的引用权限。资料标题、课程、分类、标签等业务信息由资料模块的 `POST /api/v1/resources` 处理。

服务端在计算 MD5、查询去重和落盘前校验扩展名、客户端 MIME 与真实内容。PDF、图片、7z、RAR、OLE 检查签名；TXT/Markdown 要求严格 UTF-8；ZIP/OOXML 限制条目数、单条目和总展开量、压缩比与路径。DOCX/XLSX/PPTX 还会核对内容类型和根关系，并拒绝宏部件及外部关系。数据库只保存服务端确定的 MIME。

落盘要求可用空间至少覆盖本次文件大小和配置的保留水位，使用同目录 `.part` 临时文件后原子移动。当前校验不等同于病毒或恶意文档扫描。

请求参数：

| 参数 | 类型 | 是否必填 | 说明 |
| --- | --- | --- | --- |
| `file` | file | 是 | 上传文件，`multipart/form-data` |

请求示例：

```http
POST /api/v1/files
Content-Type: multipart/form-data

file=@数据结构复习.pdf
```

响应示例 JSON：

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "fileId": 30001,
    "fileMd5": "5d41402abc4b2a76b9719d911017c592",
    "originalName": "数据结构复习.pdf",
    "fileSize": 1048576,
    "fileExt": "pdf",
    "secondUpload": false
  },
  "traceId": "f3000002"
}
```

可能的错误码：

| 错误码 | 说明 |
| --- | --- |
| `40101` | 未登录 |
| `40001` | 文件为空或参数错误 |
| `41301` | 文件过大 |
| `41501` | 文件类型不允许 |
| `50301` | 命中既有文件但其物理内容异常或正在自动恢复，未创建秒传授权 |
| `50701` | 存储可用空间低于安全水位 |
| `50001` | 文件保存失败或数据库保存失败 |

## 6. 审核模块

本节已按当前 `AuditController`、`AuditServiceImpl`、DTO/VO 和测试结果同步。审核模块首版实现管理员待审核列表、审核通过、审核拒绝、下架资料和审核记录查询；状态流转和审核记录写入由 Service 层事务保证。

### 6.1 获取待审核资料列表

| 项目 | 内容 |
| --- | --- |
| 接口名称 | 获取待审核资料列表 |
| 请求方法 | `GET` |
| URL | `/api/v1/admin/resources/pending-reviews` |
| 是否需要登录 | 是 |
| 权限要求 | 管理员 |

请求参数：

| 参数 | 类型 | 是否必填 | 说明 |
| --- | --- | --- | --- |
| `courseName` | string | 否 | 课程名称筛选 |
| `resourceType` | int | 否 | 资料类型 |
| `uploaderId` | long | 否 | 上传用户 ID |
| `pageNo` | int | 否 | 页码，默认 1 |
| `pageSize` | int | 否 | 每页数量，默认 10，最大 100 |

请求示例：

```http
GET /api/v1/admin/resources/pending-reviews?courseName=数据结构&resourceType=2&pageNo=1&pageSize=10
```

响应示例 JSON：

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "records": [
      {
        "resourceId": 20001,
        "title": "数据结构期末复习提纲",
        "description": "覆盖排序、树、图等重点内容",
        "categoryId": 10,
        "courseName": "数据结构",
        "resourceType": 2,
        "tags": ["数据结构", "复习"],
        "fileId": 30001,
        "uploaderId": 10001,
        "status": 0,
        "createdAt": "2026-07-02T10:00:00"
      }
    ],
    "pageNo": 1,
    "pageSize": 10,
    "total": 1,
    "pages": 1
  },
  "traceId": "a4000001"
}
```

可能的错误码：

| 错误码 | 说明 |
| --- | --- |
| `40101` | 未登录 |
| `40301` | 非管理员 |
| `40001` | 分页、资料类型或上传者参数错误 |

### 6.2 审核通过资料

| 项目 | 内容 |
| --- | --- |
| 接口名称 | 审核通过资料 |
| 请求方法 | `POST` |
| URL | `/api/v1/admin/resources/{resourceId}/audit-approvals` |
| 是否需要登录 | 是 |
| 权限要求 | 管理员 |

请求参数：

| 参数 | 类型 | 是否必填 | 说明 |
| --- | --- | --- | --- |
| `resourceId` | long | 是 | 路径参数，资料 ID |
| `auditReason` | string | 否 | 审核意见，最大 500 字符 |

请求示例 JSON：

```json
{
  "auditReason": "资料内容完整，允许发布"
}
```

响应示例 JSON：

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "resourceId": 20001,
    "actionType": 1,
    "beforeStatus": 0,
    "afterStatus": 1,
    "auditRecordId": 50001,
    "auditReason": "资料内容完整，允许发布",
    "approvedAt": "2026-07-02T11:00:00",
    "offlineAt": null
  },
  "traceId": "a4000002"
}
```

可能的错误码：

| 错误码 | 说明 |
| --- | --- |
| `40101` | 未登录 |
| `40301` | 非管理员 |
| `40001` | `resourceId` 不合法或审核意见超过 500 字符 |
| `40401` | 资料不存在 |
| `40901` | 当前状态不是待审核，禁止审核通过 |

### 6.3 审核拒绝资料

| 项目 | 内容 |
| --- | --- |
| 接口名称 | 审核拒绝资料 |
| 请求方法 | `POST` |
| URL | `/api/v1/admin/resources/{resourceId}/audit-rejections` |
| 是否需要登录 | 是 |
| 权限要求 | 管理员 |

请求参数：

| 参数 | 类型 | 是否必填 | 说明 |
| --- | --- | --- | --- |
| `resourceId` | long | 是 | 路径参数，资料 ID |
| `rejectReason` | string | 是 | 拒绝原因，最大 500 字符 |

请求示例 JSON：

```json
{
  "rejectReason": "文件内容与课程无关，请重新上传"
}
```

响应示例 JSON：

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "resourceId": 20001,
    "actionType": 2,
    "beforeStatus": 0,
    "afterStatus": 2,
    "auditRecordId": 50002,
    "auditReason": "文件内容与课程无关，请重新上传",
    "approvedAt": null,
    "offlineAt": null
  },
  "traceId": "a4000003"
}
```

可能的错误码：

| 错误码 | 说明 |
| --- | --- |
| `40101` | 未登录 |
| `40301` | 非管理员 |
| `40001` | `resourceId` 不合法、拒绝原因为空或超过 500 字符 |
| `40401` | 资料不存在 |
| `40901` | 当前状态不是待审核，禁止审核拒绝 |

### 6.4 下架资料

| 项目 | 内容 |
| --- | --- |
| 接口名称 | 下架资料 |
| 请求方法 | `POST` |
| URL | `/api/v1/admin/resources/{resourceId}/offline-records` |
| 是否需要登录 | 是 |
| 权限要求 | 管理员 |

请求参数：

| 参数 | 类型 | 是否必填 | 说明 |
| --- | --- | --- | --- |
| `resourceId` | long | 是 | 路径参数，资料 ID |
| `offlineReason` | string | 是 | 下架原因，最大 500 字符 |

请求示例 JSON：

```json
{
  "offlineReason": "收到举报，经核实存在版权风险"
}
```

响应示例 JSON：

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "resourceId": 20001,
    "actionType": 3,
    "beforeStatus": 1,
    "afterStatus": 3,
    "auditRecordId": 50003,
    "auditReason": "收到举报，经核实存在版权风险",
    "approvedAt": null,
    "offlineAt": "2026-07-02T12:00:00"
  },
  "traceId": "a4000004"
}
```

可能的错误码：

| 错误码 | 说明 |
| --- | --- |
| `40101` | 未登录 |
| `40301` | 非管理员 |
| `40001` | `resourceId` 不合法、下架原因为空或超过 500 字符 |
| `40401` | 资料不存在 |
| `40901` | 当前状态不是审核通过，禁止下架 |

### 6.5 获取资料审核记录

| 项目 | 内容 |
| --- | --- |
| 接口名称 | 获取资料审核记录 |
| 请求方法 | `GET` |
| URL | `/api/v1/admin/resources/{resourceId}/audit-records` |
| 是否需要登录 | 是 |
| 权限要求 | 管理员 |

请求参数：

| 参数 | 类型 | 是否必填 | 说明 |
| --- | --- | --- | --- |
| `resourceId` | long | 是 | 路径参数，资料 ID |

请求示例：

```http
GET /api/v1/admin/resources/20001/audit-records
```

响应示例 JSON：

```json
{
  "code": 0,
  "message": "success",
  "data": [
    {
      "auditRecordId": 50001,
      "resourceId": 20001,
      "auditorId": 90001,
      "actionType": 1,
      "beforeStatus": 0,
      "afterStatus": 1,
      "auditReason": "资料内容完整，允许发布",
      "createdAt": "2026-07-02T11:00:00"
    }
  ],
  "traceId": "a4000005"
}
```

可能的错误码：

| 错误码 | 说明 |
| --- | --- |
| `40101` | 未登录 |
| `40301` | 非管理员 |
| `40001` | `resourceId` 不合法 |
| `40401` | 资料不存在 |

## 7. 收藏模块

本节已按当前 `FavoriteController`、`FavoriteServiceImpl`、Mapper 和 VO 同步。四个接口均需要登录；收藏关系以 MySQL `favorite` 表为准，Redis Set 仅用于收藏状态缓存。

### 7.1 收藏资料

| 项目 | 内容 |
| --- | --- |
| 接口名称 | 收藏资料 |
| 请求方法 | `POST` |
| URL | `/api/v1/resources/{resourceId}/favorites` |
| 是否需要登录 | 是 |
| 权限要求 | 学生或管理员 |

请求参数：

| 参数 | 类型 | 是否必填 | 说明 |
| --- | --- | --- | --- |
| `resourceId` | long | 是 | 路径参数，资料 ID |

请求体：无，`resourceId` 通过路径参数传入。

响应示例 JSON：

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "resourceId": 20001,
    "favorited": true,
    "duplicateIgnored": false,
    "favoriteCount": 36,
    "hotScoreDelta": 0
  },
  "traceId": "fav00001"
}
```

说明：首次收藏返回 `duplicateIgnored=false`；如果用户已经收藏过该资料，接口按幂等成功处理并返回 `duplicateIgnored=true`，不重复增加收藏数。MySQL 事务提交后，系统会异步向四周期热门资料 ZSet 增加 `+3` 热度；响应中的 `hotScoreDelta` 仍是首版兼容字段，固定为 `0`。

可能的错误码：

| 错误码 | 说明 |
| --- | --- |
| `40101` | 未登录 |
| `40001` | 资料 ID 不合法 |
| `40401` | 资料不存在 |
| `40901` | 资料未审核通过，不能收藏 |

### 7.2 取消收藏资料

| 项目 | 内容 |
| --- | --- |
| 接口名称 | 取消收藏资料 |
| 请求方法 | `DELETE` |
| URL | `/api/v1/resources/{resourceId}/favorites` |
| 是否需要登录 | 是 |
| 权限要求 | 学生或管理员 |

请求参数：

| 参数 | 类型 | 是否必填 | 说明 |
| --- | --- | --- | --- |
| `resourceId` | long | 是 | 路径参数，资料 ID |

请求体：无，`resourceId` 通过路径参数传入。

响应示例 JSON：

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "resourceId": 20001,
    "favorited": false,
    "duplicateIgnored": false,
    "favoriteCount": 35,
    "hotScoreDelta": 0
  },
  "traceId": "fav00002"
}
```

说明：取消不存在或已取消的收藏记录返回 `40401`。MySQL 事务提交后，系统会异步向四周期热门资料 ZSet 扣减 `-3` 热度；响应中的 `hotScoreDelta` 仍是首版兼容字段，固定为 `0`。

可能的错误码：

| 错误码 | 说明 |
| --- | --- |
| `40101` | 未登录 |
| `40001` | 资料 ID 不合法 |
| `40401` | 收藏记录不存在或已取消 |

### 7.3 获取我的收藏列表

| 项目 | 内容 |
| --- | --- |
| 接口名称 | 获取我的收藏列表 |
| 请求方法 | `GET` |
| URL | `/api/v1/users/me/favorites` |
| 是否需要登录 | 是 |
| 权限要求 | 学生或管理员 |

请求参数：

| 参数 | 类型 | 是否必填 | 说明 |
| --- | --- | --- | --- |
| `pageNo` | int | 否 | 页码，默认 `1`，最小 `1` |
| `pageSize` | int | 否 | 每页数量，默认 `10`，范围 `1-100` |

请求示例：`GET /api/v1/users/me/favorites?pageNo=1&pageSize=10`

响应示例 JSON：

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "records": [
      {
        "resourceId": 20001,
        "title": "数据结构期末复习提纲",
        "courseName": "数据结构",
        "downloadCount": 128,
        "favoriteCount": 35,
        "createdAt": "2026-07-02 10:00:00",
        "favoriteAt": "2026-07-02 13:00:00"
      }
    ],
    "pageNo": 1,
    "pageSize": 10,
    "total": 1,
    "pages": 1
  },
  "traceId": "fav00003"
}
```

可能的错误码：

| 错误码 | 说明 |
| --- | --- |
| `40101` | 未登录 |
| `40001` | 分页参数错误 |

### 7.4 查询资料收藏状态

| 项目 | 内容 |
| --- | --- |
| 接口名称 | 查询资料收藏状态 |
| 请求方法 | `GET` |
| URL | `/api/v1/resources/{resourceId}/favorite-status` |
| 是否需要登录 | 是 |
| 权限要求 | 学生或管理员 |

请求参数：

| 参数 | 类型 | 是否必填 | 说明 |
| --- | --- | --- | --- |
| `resourceId` | long | 是 | 路径参数，资料 ID |

请求体：无，`resourceId` 通过路径参数传入。

响应示例 JSON：

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "resourceId": 20001,
    "favorited": true
  },
  "traceId": "fav00004"
}
```

可能的错误码：

| 错误码 | 说明 |
| --- | --- |
| `40101` | 未登录 |
| `40001` | 资料 ID 不合法 |

说明：该接口只判断当前用户是否存在有效收藏关系；资料已下架或删除时，已有收藏关系仍按 `favorite.status` 返回。

## 8. 下载模块

> 本节已按当前 `DownloadController`、`DownloadServiceImpl`、VO 和真实代码同步。下载模块首版实现创建下载记录、文件流返回和我的下载记录查询；已接入 Redis 滑动窗口限流、下载去重、下载量增量统计和排行榜热度联动。文件流接口返回二进制流，不走 `ApiResponse` JSON 包装。首版仍未实现下载地址过期机制。

### 8.1 创建下载记录并获取下载地址

| 项目 | 内容 |
| --- | --- |
| 接口名称 | 创建下载记录并获取下载地址 |
| 请求方法 | `POST` |
| URL | `/api/v1/resources/{resourceId}/download-records` |
| 是否需要登录 | 是 |
| 权限要求 | 学生或管理员 |

路径参数：

| 参数 | 类型 | 是否必填 | 说明 |
| --- | --- | --- | --- |
| `resourceId` | long | 是 | 资料 ID |

请求体为空，客户端 IP 和 User-Agent 由服务端从请求上下文提取。

请求示例：

```http
POST /api/v1/resources/20001/download-records
Authorization: Bearer eyJhbG...
```

响应示例 JSON：

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "downloadRecordId": 60001,
    "resourceId": 20001,
    "fileId": 30001,
    "downloadUrl": "/api/v1/download-records/60001/file",
    "downloadTicket": "一次性随机票据",
    "expireSeconds": 60,
    "counted": true
  },
  "traceId": "down0001"
}
```

响应字段说明：

| 字段 | 说明 |
| --- | --- |
| `downloadRecordId` | 下载记录 ID，请求文件流时作为路径参数 |
| `downloadUrl` | 文件流下载地址 |
| `downloadTicket` | 一次性下载票据；仅在本次响应中返回，使用后立即失效 |
| `counted` | `true` 表示本次下载计入了下载量；去重期内重复下载返回 `false` |
| `expireSeconds` | 一次性下载票据有效期，当前为 60 秒 |

实现说明：

- 进入核心业务前执行 Redis 滑动窗口限流（用户维度和 IP 维度）。
- 校验资料存在且为 `APPROVED`，否则拒绝。
- 文件保护开启时先确认物理文件健康；异常或恢复中返回 `50301`，不写下载成功记录、不签发票据。
- 写入 `download_record`（`download_status = 1`）。
- 通过 Redis `SETNX` 去重 Key（TTL 10 分钟）判断是否计入下载量。
- 下载量增量写 Redis Hash `crp:stats:resource:download:delta`，不在本接口直接 `UPDATE resource.download_count`；后续定时任务以 UUID 隔离批次和 MySQL 幂等明细安全同步，接口请求与响应不变。
- 仅当去重与增量写入均成功时，排行榜模块对四周期热门资料 ZSet 执行 `ZINCRBY +5`；Redis 热度更新异常不影响已成功的下载记录。

可能的错误码：

| 错误码 | 说明 |
| --- | --- |
| `40101` | 未登录 |
| `40001` | `resourceId` 不合法 |
| `40401` | 资料或文件不存在 |
| `40901` | 资料未审核通过或已下架，不可下载 |
| `42901` | 下载过于频繁，触发限流阈值 |
| `50301` | 文件异常或正在自动恢复，请稍后重试 |
| `50001` | 文件不存在或服务端异常 |

### 8.2 下载文件流

| 项目 | 内容 |
| --- | --- |
| 接口名称 | 下载文件流 |
| 请求方法 | `GET` |
| URL | `/api/v1/download-records/{downloadRecordId}/file` |
| 是否需要登录 | 是 |
| 权限要求 | 下载记录所属用户，且必须提交未过期、未使用的一次性票据 |

路径参数：

| 参数 | 类型 | 是否必填 | 说明 |
| --- | --- | --- | --- |
| `downloadRecordId` | long | 是 | 下载记录 ID，来自 8.1 返回的 `downloadRecordId` |

请求示例：

```http
GET /api/v1/download-records/60001/file
Authorization: Bearer eyJhbG...
X-Download-Ticket: 一次性随机票据
```

响应说明：

- `X-Download-Ticket` 必填；票据与当前用户、下载记录绑定，并通过 Redis Lua 原子消费。
- 票据无效、过期或重复使用时拒绝取流；Redis 不可用时安全关闭，不退化为仅凭记录 ID 下载。
- 取流前重新校验资料仍为 `APPROVED` 且文件未变更，防止已下架资料继续下载。
- 文件保护开启时，确认文件健康后才消费票据；恢复窗口返回 `50301`，票据不会因此提前作废。

该接口返回**文件二进制流**，不经过 `ApiResponse` JSON 包装。成功时 HTTP 状态码为 `200`，响应头包含：

| 响应头 | 说明 |
| --- | --- |
| `Content-Type` | 固定为 `application/octet-stream`，不信任历史客户端 MIME |
| `Content-Disposition` | `attachment; filename="..."`，文件名使用 RFC 5987 `filename*=UTF-8''` 编码以兼容中文 |
| `Content-Length` | 文件字节数 |
| `Cache-Control` | `private, no-store` |
| `X-Content-Type-Options` | `nosniff` |

失败时由全局异常处理器返回 JSON 格式错误响应，结构与通用约定一致。

实现说明：

- 校验下载记录存在，不存在返回 `40401`。
- 校验归属：记录 `user_id` 等于当前用户或当前用户为管理员（`role = 2`），否则返回 `40301`。
- 通过 `download_record.file_id` 关联 `file_info` 定位物理文件路径。
- 调用 `FileStorageService.loadAsResource` 读取文件流，内部含路径穿越防护。
- 不在数据库事务中执行文件 IO。

可能的错误码：

| 错误码 | 说明 |
| --- | --- |
| `40101` | 未登录 |
| `40001` | `downloadRecordId` 不合法 |
| `40301` | 无权访问该下载记录（非本人且非管理员） |
| `40401` | 下载记录或文件不存在 |
| `50301` | 文件异常或正在自动恢复，请稍后重试 |
| `50001` | 文件读取失败 |

### 8.3 获取我的下载记录

| 项目 | 内容 |
| --- | --- |
| 接口名称 | 获取我的下载记录 |
| 请求方法 | `GET` |
| URL | `/api/v1/users/me/download-records` |
| 是否需要登录 | 是 |
| 权限要求 | 学生或管理员，只查自己的记录 |

查询参数：

| 参数 | 类型 | 是否必填 | 说明 |
| --- | --- | --- | --- |
| `pageNo` | int | 否 | 页码，默认 1 |
| `pageSize` | int | 否 | 每页数量，默认 10，最大 100 |

请求示例：

```http
GET /api/v1/users/me/download-records?pageNo=1&pageSize=10
Authorization: Bearer eyJhbG...
```

响应示例 JSON：

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "records": [
      {
        "downloadRecordId": 60001,
        "resourceId": 20001,
        "title": "数据结构期末复习提纲",
        "fileId": 30001,
        "downloadStatus": 1,
        "createdAt": "2026-07-02T14:00:00"
      }
    ],
    "pageNo": 1,
    "pageSize": 10,
    "total": 1,
    "pages": 1
  },
  "traceId": "down0003"
}
```

响应字段说明：

| 字段 | 说明 |
| --- | --- |
| `downloadRecordId` | 下载记录 ID |
| `resourceId` | 被下载资料 ID |
| `title` | 资料标题，来自 `resource` 表关联查询 |
| `fileId` | 被下载文件 ID |
| `downloadStatus` | 下载状态：1 成功，2 失败 |
| `createdAt` | 下载时间 |

实现说明：

- 只按当前登录用户 ID 查询，不接受前端传入 `userId`，避免越权。
- 列表按 `created_at DESC, id DESC` 排序，匹配数据库索引 `idx_download_user_created`。
- 资料标题通过 `resource` 表批量关联获取，不暴露 `user_ip`、`user_agent` 等审计字段。

可能的错误码：

| 错误码 | 说明 |
| --- | --- |
| `40101` | 未登录 |
| `40001` | 分页参数错误 |

## 9. 排行榜模块

### 9.1 获取热门资料排行榜

| 项目 | 内容 |
| --- | --- |
| 接口名称 | 获取热门资料排行榜 |
| 请求方法 | `GET` |
| URL | `/api/v1/rankings/resources/hot` |
| 是否需要登录 | 否 |
| 权限要求 | 无 |

请求参数：

| 参数 | 类型 | 是否必填 | 说明 |
| --- | --- | --- | --- |
| `limit` | int | 否 | 返回数量，默认 10，最大 50 |
| `categoryId` | long | 否 | 分类 ID |
| `period` | string | 否 | 时间范围：`daily`、`weekly`、`monthly`、`all` |

请求示例 JSON：

```json
{
  "limit": 10,
  "categoryId": 10,
  "period": "weekly"
}
```

响应示例 JSON：

```json
{
  "code": 0,
  "message": "success",
  "data": [
    {
      "rank": 1,
      "resourceId": 20001,
      "title": "数据结构期末复习提纲",
      "courseName": "数据结构",
      "downloadCount": 128,
      "favoriteCount": 35,
      "hotScore": 745.0
    }
  ],
  "traceId": "rank0001"
}
```

说明：日、周、月榜读取 `crp:rank:resource:hot:{period}:{bucket}`，统一使用 `Asia/Shanghai`：日桶为 `yyyy-MM-dd`，周桶为当周周一日期，月桶为 `yyyy-MM`。跨自然周期边界自动读新桶，无需定时清零；`all` 固定为 `crp:rank:resource:hot:all`。只返回 `status = 1` 的资料。

Redis 未装配或读取异常时，日/周/月返回空列表，不用历史总量兜底；只有 `all` 按 `resource.hot_score DESC, download_count DESC, id DESC` 查询 MySQL 快照。当前 Key 不存在返回空列表。当前桶仅统计上线后本周期发生的净行为热度；取消收藏在发生当期扣分，允许负分，不能理解为当期新增收藏数量。

可能的错误码：

| 错误码 | 说明 |
| --- | --- |
| `40001` | `limit` 或 `period` 参数错误 |
| `50001` | 仅 all 总榜：Redis 不可用且 MySQL 兜底查询失败 |

### 9.2 获取热门搜索词排行榜

| 项目 | 内容 |
| --- | --- |
| 接口名称 | 获取热门搜索词排行榜 |
| 请求方法 | `GET` |
| URL | `/api/v1/rankings/search-keywords/hot` |
| 是否需要登录 | 否 |
| 权限要求 | 无 |

请求参数：

| 参数 | 类型 | 是否必填 | 说明 |
| --- | --- | --- | --- |
| `limit` | int | 否 | 返回数量，默认 10，最大 50 |
| `period` | string | 否 | 时间范围：`daily`、`weekly`、`monthly` |

请求示例 JSON：

```json
{
  "limit": 10,
  "period": "daily"
}
```

响应示例 JSON：

```json
{
  "code": 0,
  "message": "success",
  "data": [
    {
      "rank": 1,
      "keyword": "数据结构",
      "searchCount": 256
    },
    {
      "rank": 2,
      "keyword": "操作系统",
      "searchCount": 198
    }
  ],
  "traceId": "rank0002"
}
```

说明：该接口读取 Redis ZSet `crp:rank:search:keyword:{period}:{bucket}`，使用 `Asia/Shanghai` 的当日日期、当周周一日期或当月年月，仅查询当前自然周期。Redis 未装配、Key 缺失或读取异常时返回空列表，读取异常记录日志，不返回 `50001`。

资料与热词周期桶均在周期结束后额外保留日 2 天、周 14 天、月 60 天，使用固定绝对过期时间；保留期不延长统计范围。升级需统一切换实例，新桶从升级后行为开始，不复制旧无日期 Key 的历史累计分数，也不提供历史桶查询。

可能的错误码：

| 错误码 | 说明 |
| --- | --- |
| `40001` | 参数错误 |

### 9.3 管理员手动重建热门资料总榜

| 项目 | 内容 |
| --- | --- |
| 接口名称 | 手动重建热门资料总榜 |
| 请求方法 | `POST` |
| URL | `/api/v1/admin/rankings/resources/hot/rebuild` |
| 是否需要登录 | 是 |
| 权限要求 | 管理员（JWT 中 `role = 2`） |
| 请求参数 | 无 |

响应示例：

```json
{
  "code": 0,
  "message": "success",
  "data": null,
  "traceId": "rank-rebuild-001"
}
```

说明：接口按 MySQL 中已审核通过资料的下载量、收藏量和浏览量重新构建 Redis `all` 总榜。手动调用会等待已有重建完成后再执行本次重建，不会以“跳过”伪装成功。重建过程持有总榜维护**写锁**并以 `RENAME` 原子替换正式榜；下载、收藏、取消收藏和下架对 `all` 榜的实时写入持有同一读写锁的**读锁**，若重建正在进行会等待替换完成后再写入新榜，避免实时热度被覆盖丢失。日榜、周榜、月榜不受该锁阻塞。

可能的错误码：

| 错误码 | 说明 |
| --- | --- |
| `40101` | 未登录或登录上下文缺失 |
| `40301` | 当前用户不是管理员 |
| `50001` | Redis 或重建过程发生未处理的服务端异常 |

## 10. 搜索模块

> 10.1 搜索资料接口已按当前 `SearchController`、`SearchServiceImpl`、`SearchResourceQueryDTO` 和 `SearchResourceVO` 同步，接口已实现并通过全量测试。首版基于 MySQL 模糊查询，非空关键词写入 Redis 热门搜索词 ZSet；首版未实现搜索限流，`42901` 为设计预留错误码。10.2 搜索建议接口仍为后续任务，尚未实现。

### 10.1 搜索资料

| 项目 | 内容 |
| --- | --- |
| 接口名称 | 搜索资料 |
| 请求方法 | `GET` |
| URL | `/api/v1/search/resources` |
| 是否需要登录 | 否 |
| 权限要求 | 无，强制只返回 `APPROVED` 资料 |

请求参数：

| 参数 | 类型 | 是否必填 | 说明 |
| --- | --- | --- | --- |
| `keyword` | string | 否 | 搜索关键词 |
| `categoryId` | long | 否 | 分类 ID |
| `courseName` | string | 否 | 课程名称 |
| `resourceType` | int | 否 | 资料类型 |
| `tag` | string | 否 | 标签 |
| `sortBy` | string | 否 | 排序：`createdAt`、`downloadCount`、`favoriteCount`、`hotScore` |
| `order` | string | 否 | `asc` 或 `desc`，默认 `desc` |
| `pageNo` | int | 否 | 页码 |
| `pageSize` | int | 否 | 每页数量 |

请求示例 JSON：

```json
{
  "keyword": "数据结构",
  "categoryId": 10,
  "courseName": "数据结构",
  "resourceType": 2,
  "tag": "复习",
  "sortBy": "hotScore",
  "order": "desc",
  "pageNo": 1,
  "pageSize": 10
}
```

响应示例 JSON：

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "records": [
      {
        "resourceId": 20001,
        "title": "数据结构期末复习提纲",
        "description": "覆盖排序、树、图等重点内容",
        "courseName": "数据结构",
        "resourceType": 2,
        "tags": ["数据结构", "复习", "期末"],
        "downloadCount": 128,
        "favoriteCount": 35,
        "hotScore": 745.0,
        "createdAt": "2026-07-02 10:00:00"
      }
    ],
    "pageNo": 1,
    "pageSize": 10,
    "total": 1,
    "pages": 1
  },
  "traceId": "search001"
}
```

说明：

- 服务端必须固定追加 `status = APPROVED` 查询条件。
- 非空关键词会写入 Redis 热门搜索词排行榜。
- 后续接入 Elasticsearch 时，该接口路径和响应结构保持不变，只替换搜索实现。

可能的错误码：

| 错误码 | 说明 |
| --- | --- |
| `40001` | 搜索参数或分页参数错误（关键词/课程名/标签过长、分类 ID 非正、资料类型或排序字段/方向非法、分页越界） |
| `42901` | 搜索过于频繁（设计预留，首版未实现搜索限流） |
| `50001` | 搜索服务异常（数据库查询异常等由全局异常兜底） |

### 10.2 获取搜索建议

| 项目 | 内容 |
| --- | --- |
| 接口名称 | 获取搜索建议 |
| 请求方法 | `GET` |
| URL | `/api/v1/search/suggestions` |
| 是否需要登录 | 否 |
| 权限要求 | 无 |

请求参数：

| 参数 | 类型 | 是否必填 | 说明 |
| --- | --- | --- | --- |
| `prefix` | string | 是 | 搜索前缀 |
| `limit` | int | 否 | 返回数量，默认 10 |

请求示例 JSON：

```json
{
  "prefix": "数据",
  "limit": 10
}
```

响应示例 JSON：

```json
{
  "code": 0,
  "message": "success",
  "data": [
    "数据结构",
    "数据库原理",
    "数据结构期末"
  ],
  "traceId": "search002"
}
```

说明：初期可从热门搜索词 Redis ZSet 或 MySQL 课程名中生成建议，后续可切换 Elasticsearch completion suggester。

可能的错误码：

| 错误码 | 说明 |
| --- | --- |
| `40001` | 前缀为空或过长 |
| `42901` | 请求过于频繁 |

## 11. 接口设计亮点总结

| 能力 | 对应接口 | 体现点 |
| --- | --- | --- |
| 文件 MD5 去重 | `GET /api/v1/files/check` | 仅对已获授权的当前用户返回 `fileId`；未授权时必须实际上传并由服务端验算内容 |
| 上传后待审核 | `POST /api/v1/resources` | 创建资料后状态为 `PENDING_REVIEW` |
| 审核状态流转 | 审核模块接口 | 通过、拒绝、下架都校验状态机并写 `audit_record` |
| 非公开资料隔离 | `GET /api/v1/search/resources` | 强制只返回 `APPROVED` 资料 |
| 搜索热词 | 搜索接口、热门搜索词接口 | 搜索时写 Redis ZSet，排行榜直接读取 Redis |
| 下载限流 | `POST /api/v1/resources/{resourceId}/download-records` | 使用 Redis 限流，防止刷下载量 |
| 下载统计 | 下载模块接口 | 下载量先写 Redis Hash，再定时同步 MySQL |
| 收藏防重复 | 收藏模块接口 | `user_id + resource_id` 唯一索引，接口幂等返回 |
| 热门资料排行 | `GET /api/v1/rankings/resources/hot` | Redis ZSet 实时排行，MySQL 快照兜底 |

## 12. 后续可扩展接口

- 举报资料：`POST /api/v1/resources/{resourceId}/reports`
- 评论资料：`POST /api/v1/resources/{resourceId}/comments`
- 管理员查看下载趋势：`GET /api/v1/admin/resources/{resourceId}/download-statistics`
- 管理员查看用户上传统计：`GET /api/v1/admin/users/{userId}/upload-statistics`
- Elasticsearch 高亮搜索：保持 `GET /api/v1/search/resources` 不变，在响应中增加 `highlights`
- RocketMQ 事件查询：`GET /api/v1/admin/events/resource-events`
## 补充：管理员读取待审核文件

### GET `/api/v1/admin/resources/{resourceId}/review-file`

- 权限：仅管理员。
- 资料状态：仅 `PENDING_REVIEW`。
- 响应：二进制文件流；PDF、JPEG、PNG、TXT、Markdown 可内联，其他格式作为附件下载。
- 安全响应头：`Cache-Control: private, no-store`、`X-Content-Type-Options: nosniff`、`Content-Security-Policy: sandbox`。
- 常见错误：未登录 `40101`、非管理员 `40301`、资料或文件不存在 `40401`、资料已不在待审核状态 `40901`、文件异常或正在自动恢复 `50301`。
- 说明：接口只接受 resourceId，并读取该资料在数据库中关联的 fileId，不接受客户端独立传入 fileId。


## 认证刷新协议说明入口

正式契约已同步到 [3.2 登录](#32-用户登录)、[3.3 退出](#33-用户退出登录) 和 [3.5 刷新](#35-刷新登录凭据)。端到端流程、错误优先顺序、旧客户端与存储边界见 [生命周期指南](../modules/01-auth-token-lifecycle.md)。本轮仅文档同步，不代表代码已合入main或部署。

## 课程资料助手

### POST `/api/v1/assistant/recommendations`

使用现有 `Authorization: Bearer <accessToken>` 鉴权。请求体为 JSON，`question` 必填，长度最多 240 字符。

```json
{
  "question": "想复习数据库索引，有相关笔记吗？"
}
```

返回统一响应。以下 `data` 中的资料标题及 ID 用于说明格式。

```json
{
  "status": "MATCHED",
  "recommendations": [
    {
      "resourceId": 42,
      "title": "数据库索引复习笔记",
      "courseName": "数据库",
      "reason": "资料信息匹配关键词「索引」，所属课程「数据库」符合筛选条件，符合所选资料类型。"
    }
  ]
}
```

| 状态 | 含义 |
| --- | --- |
| `MATCHED` | 查到匹配的已审核资料，最多 3 条，`resourceId` 可用于打开原资料详情 |
| `NO_MATCH` | 已执行公开检索，匹配结果为空 |
| `NEEDS_CLARIFICATION` | 问句中缺少可用的课程或主题，请补充后重试 |
| `UNAVAILABLE` | 模型配置缺失、调用失败或输出无法解析，可转到普通搜索 |

后三种状态的 `recommendations` 为空数组。空白或超长问题返回 HTTP 400 / `40001`，缺少或无效登录凭据时返回现有 HTTP 401 业务码。结果依赖审核通过资料的元数据，助手检索跳过公开热词统计。模型服务接收问题和固定指令，应用侧不会附加文件、资料详情或平台身份凭证。

[课程资料助手开发文档](../modules/11-course-resource-assistant-development-process.md)
