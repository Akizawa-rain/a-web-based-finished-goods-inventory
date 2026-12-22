# Finished Goods Inventory

单仓库成品库存管理毕业设计。Vue + Spring Boot + MySQL，Java 17，数量使用整数。

## 结构

- frontend/src/main.js：页面、表单、中英文文案。
- frontend/src/style.css：页面样式。
- backend/src/main/java/com/akizawa/inventory/InventoryController.java：接口、权限检查、SQL 与事务。
- backend/src/main/resources/schema.sql：数据库表。

## 运行

需要 Java 17、Maven 3.9、Node.js 22.12+、MySQL 8。

创建 inventory 数据库及独立数据库账号，授予该库权限。设置环境变量 DB_USER、DB_PASSWORD、ADMIN_PASSWORD（至少12个字符）。DB_URL 默认为 jdbc:mysql://localhost:3306/inventory?connectionTimeZone=Asia/Shanghai。RESTORE_DAYS 默认为7。

在 backend 中运行 mvn spring-boot:run。在 frontend 中运行 npm ci，然后 npm run dev，访问输出的本地地址。前端将 /api 转发至后端8080。

首次启动创建 admin 账号。初始密码由 ADMIN_PASSWORD 指定。登录后创建审核员及仓管员账号。不得审核自己的申请。密码请勿提交仓库。

## 规则

固定 ADMIN、REVIEWER、WAREHOUSE 角色，管理员调整角色权限，同角色账号共享权限。管理员保留账号、权限及查看权限，避免锁死系统。

提交单据时库存不变，批准时原子更新单据、库存与流水。行锁避免并发超扣，唯一请求标识阻止重复提交，审核状态阻止重复记账。

未生效单据软删除后默认7天内恢复。已批准记录通过冲销纠错并保留原流水。冲销入库时库存不足会拒绝。冲销后7天内可恢复，需同时具备恢复与审核权限。恢复重新校验库存并新增流水。

已关联单据的产品禁止删除。新产品初始库存为零，已有库存通过入库申请录入。

新增、修改、提交、审批、删除、恢复和授权均记录日志。设置页切换中文英文，保存在当前浏览器。

## 验证与待办

这是开发版本。需要配置 MySQL 后完成端到端场景验收。列表暂全量加载，错误信息主要使用英文。统计支持周、月、季度、年和自定义时间及重点产品筛选。
