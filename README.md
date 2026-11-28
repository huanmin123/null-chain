# null-chain

> 空链：让 Java 的多层判空变成一条能告诉你“空在哪一步”的链。

[![Maven Central](https://img.shields.io/maven-central/v/com.gitee.huanminabc/null-chain-core?label=Maven%20Central)](https://central.sonatype.com/artifact/com.gitee.huanminabc/null-chain-core)
[![JDK](https://img.shields.io/badge/JDK-8%20%7C%2017%20%7C%2021%20%7C%2025-blue)](#兼容性)
[![License](https://img.shields.io/badge/license-Apache--2.0-green)](./LICENSE)

`null-chain` 是面向 Java 8+ 的空值安全链式编程库。它把多级对象访问、平级字段判空、空串/空白串、集合内空值收进一条链，并在空值出现时给出完整链路，直接指出“空在哪一步”。

## 为什么用它

- **少写嵌套 if**：`user.getAddress().getCity()` 任一层为 `null`，后续自动短路，不再写三层 `if`。
- **空值可诊断**：`get()` 失败时，异常自带 `Null.of->map->map?` 链路，能定位到具体节点，而不是只抛一个 NPE。
- **批量校验**：`NullCheck` 一次检查多个字段，收集所有空节点后统一抛错，适合接口入参和数据清洗。
- **JDK 8 基线**：老系统可直接用；JDK 8/17/21/25 已验证构建与定向测试。

## 5 分钟上手

### Maven

```xml
<dependency>
    <groupId>com.gitee.huanminabc</groupId>
    <artifactId>null-chain-core</artifactId>
    <version>2.0.1-RELEASE</version>
</dependency>
```

### Gradle

```groovy
implementation 'com.gitee.huanminabc:null-chain-core:2.0.1-RELEASE'
```

> 只使用核心判空链时，以上依赖即可。`2.0.1` 仍会通过 `core` 传递扩展依赖；从下一版本（2.1.0）起，HTTP/SSE/WebSocket 需要额外添加 OkHttp，NF 需要 JEXL3 + Caffeine，`createEmpty/orEmpty` 需要 ByteBuddy。详见[可选依赖](https://gitee.com/huanminabc/jparent/blob/master/docs/null-chain/operations/可选依赖.md)。

### 一条链完成多级判空

```java
import com.gitee.huanminabc.nullchain.Null;

String city = Null.of(user)
        .map(User::getAddress)
        .map(Address::getCity)
        .orElse("未知城市");
```

`user` 为 `null`、`address` 为 `null`、`city` 为空串或空白串时，都会走 `orElse`，不会抛 `NullPointerException`。

> 不要写裸 `Null.of(null)`：`of` 有多个重载，裸 null 字面量无法确定类型。需要空链时用 `Null.empty()`；需要具体类型的空值入口时用 `Null.of((String) null)`，或先声明有类型的变量。

### 空在哪一步，链会告诉你

```java
import com.gitee.huanminabc.nullchain.Null;
import com.gitee.huanminabc.nullchain.common.NullChainException;

try {
    String roleName = Null.of(user)
            .map(User::getRole)
            .map(Role::getName)
            .get();
} catch (NullChainException e) {
    // 异常信息包含链路，例如：Null.of->map->map?
    log.warn("角色名为空，链路：{}", e.getMessage());
}
```

### 一次收集多个空字段

```java
import com.gitee.huanminabc.nullchain.Null;

Null.ofCheck(user)
        .of(User::getId)
        .of(User::getName)
        .of(User::getEmail)
        .doThrow(IllegalArgumentException.class, "用户信息不完整");
// 异常信息会列出所有为空的字段，而不是遇到第一个空就停止
```

### 集合和流

```java
import com.gitee.huanminabc.nullchain.Null;

List<String> names = Null.ofStream(users)
        .map(User::getName)
        .filter(Objects::nonNull)
        .collect(Collectors.toList());
```

## 和 Optional 的关系

`Optional` 适合作为方法返回值表达“可能没有”；`null-chain` 适合在数据访问、接口聚合、入参校验中把判空流程写成一条链。两者不冲突，也不需要二选一。

| 能力 | `Optional` | `null-chain` |
| --- | --- | --- |
| 多级对象访问 | 每层需要 `flatMap` 并返回 `Optional` | 直接用 `map` 短路 |
| 空串/空白串 | 不处理 | `Null.of`/`is()` 视为空 |
| 集合内空值 | 不处理 | `NullStream` 处理 |
| 批量收集所有空字段 | 不直接支持 | `NullCheck` |
| 空值位置诊断 | 无 | 链路日志指出空节点 |
| 定位 | 返回值容器 | 数据访问与校验管道 |

### 适用

- 接口聚合、DTO 转换、配置读取
- 多级对象/嵌套属性访问
- 接口入参校验、数据清洗
- 仍在使用 JDK 8 的老系统

### 不适用

- 替代语言级 null safety 或 JSpecify 注解体系
- 替代 Bean Validation 的全部校验能力
- 作为公共 API 的返回值契约（优先 `Optional` 或显式异常）
- 对依赖体积极其敏感、要求零传递依赖的场景（当前 `core` 仍聚合了扩展能力，见下方模块说明）

## 模块

| 模块 | 说明 |
| --- | --- |
| `null-chain-core` | 链式判空、`NullCheck`、`NullStream`、类型转换、日期、计算；当前 2.0.1 还聚合了 JSON、HTTP、任务和 NF 脚本等扩展 |
| `null-chain-work` | 文件、哈希、Base64、序列化等工具与任务 |
| `null-chain-boot-starter` | Spring Boot 2 / Spring 5.3 自动注册 `@NullLabel` 工具和任务 |
| `null-chain-boot-starter-spring6` | Spring 6 / Boot 3 自动配置，与上者互斥，不能同时引入 |
| `null-chain-boot-dubbo` | Dubbo 参数判空 Filter |
| `null-chain-test` | 测试与示例，不作为运行时依赖；2.1.0 起不再发布到 Maven Central |

> 当前 2.0.1 的 `null-chain-core` 仍聚合了 JSON、HTTP、任务和 NF 脚本等扩展；下一版本（2.1.0）起 OkHttp、JEXL、Caffeine、ByteBuddy 改为 optional，只使用判空 API 的项目不会再被动引入。独立拆模块放在后续 2.x。

## 兼容性

| 项目 | 说明 |
| --- | --- |
| JDK | 8 基线；8/17/21/25 已验证构建与定向测试，其余版本未承诺官方支持 |
| Spring | Spring 5.3 使用 `null-chain-boot-starter`；Spring 6 / Boot 3 使用 `null-chain-boot-starter-spring6`，两条线互斥 |
| 虚拟线程 | JDK 21+ 可选引入 `jcommon-jdk21`；任务组和 SSE 自动切换到虚拟线程 |
| 当前发布版本 | `2.0.1-RELEASE`（2026-11-28）；源码版本 `2.1.0-RELEASE` 待发布 |

## 文档

- [项目文档入口](https://gitee.com/huanminabc/jparent/blob/master/docs/null-chain/README.md)
- [快速入门](https://gitee.com/huanminabc/jparent/blob/master/docs/null-chain/02-快速入门.md)
- [可选依赖](https://gitee.com/huanminabc/jparent/blob/master/docs/null-chain/operations/可选依赖.md)
- [核心 API](https://gitee.com/huanminabc/jparent/blob/master/docs/null-chain/03-核心API.md)
- [多级判空](https://gitee.com/huanminabc/jparent/blob/master/docs/null-chain/09-多级判空.md)
- [最佳实践](https://gitee.com/huanminabc/jparent/blob/master/docs/null-chain/12-最佳实践.md)
- [版本更新记录](https://gitee.com/huanminabc/jparent/blob/master/docs/null-chain/CHANGELOG.md)

本 README 只作仓库入口；项目契约以 `jparent/docs/null-chain` 下的文档为准。

## 项目状态

- 当前发布版本：`2.0.1-RELEASE`；源码版本：`2.1.0-RELEASE`（待发布）
- 构建矩阵：JDK 8/17/21/25
- 后续计划：2.1.0 可选依赖收窄（HTTP/NF/createEmpty 按需引入）、后续 2.x 评估模块拆分、补充英文文档和更多可运行示例
- 问题反馈：<https://gitee.com/huanminabc/null-chain/issues>

如果它解决了你的问题，欢迎在 Gitee 点 Star 或提 Issue。

## English

`null-chain` is a null-safe fluent API for Java 8+. It handles deep null chains, blank strings, collections, and batch field validation, and reports the exact step where a value became null.

```java
String city = Null.of(user)
        .map(User::getAddress)
        .map(Address::getCity)
        .orElse("unknown");
```

- Maven: `com.gitee.huanminabc:null-chain-core:2.0.1-RELEASE`
- Documentation (Chinese): <https://gitee.com/huanminabc/jparent/blob/master/docs/null-chain/README.md>
- License: Apache-2.0
