# Spec Delta

## ADDED Requirements

### Requirement: 健康扫描与主题目录维护必须具有独立精确权限

服务端权限目录 SHALL 定义 `knowledge:health:scan` 和 `knowledge:gap:topic:manage`。前者只授权启动单空间相似度候选扫描，后者只授权维护全局知识问题主题目录。两项权限按当前有效主体的持久角色权限并集精确匹配，彼此不蕴含，也不由 `knowledge:health:read`、空间 manage、`space:manage-all`、知识问题单 assign/handle 或管理员角色名称代替。

#### Scenario: 雷达读取不能启动扫描
- **WHEN** 用户持有 knowledge:health:read 和目标空间管理资格，但没有 knowledge:health:scan
- **THEN** 用户可读取允许的雷达信息，但启动扫描被拒绝

#### Scenario: 问题处理不能维护主题目录
- **WHEN** 用户持有 knowledge:gap:assign 或 knowledge:gap:handle，但没有 knowledge:gap:topic:manage
- **THEN** 用户仍可按问题分类资格分类可访问问题，但不能维护全局主题目录

### Requirement: 新权限初始化必须一次性且遵守未知权限兼容边界

首次迁移 SHALL 仅向迁移时已有的 ROLE_ADMIN 一次性绑定新增健康扫描和主题目录管理权限；空库正式引导新管理员角色时纳入完整权限目录。其他既有角色不得隐式获权，后续启动或重复引导 MUST NOT 恢复已撤销绑定。新增绑定前须排空不识别新权限目录的旧 app，保留未知权限拒绝启动约束。

#### Scenario: 撤销后重启
- **WHEN** 管理员已撤销既有角色的扫描或主题管理权限并重启服务
- **THEN** 启动和权限引导不重新授予已撤销权限

#### Scenario: 旧 app 与新增权限迁移
- **WHEN** 数据库已写入新增权限但仍有不识别这些权限 code 的旧 app 实例
- **THEN** 发布流程不得混部或以忽略未知权限方式继续运行
