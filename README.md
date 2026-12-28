# ShortLink · 短链接管理与访问统计

基于 Java 17 和 Spring Boot 的短链接服务，支持短链创建、分组、回收站、有效期管理和访问统计。管理端按用户隔离资源，访客通过短码直接跳转。统计链路支持同步写库、Redis Stream 和 RocketMQ 三种模式。

[性能报告](docs/benchmark/performance-test.md) · [压测复现](docs/benchmark/README.md) · [逐轮数据](docs/benchmark/runs.csv)

## 一次访问如何完成

~~~mermaid
flowchart LR
    U[管理端] --> G[Gateway] --> A[Admin]
    A --> P[Project]
    V[访客] --> P
    P --> R[(Redis)]
    P --> D[(MySQL)]
    P -->|异步统计| M[Redis Stream 或 RocketMQ]
    M --> C[Project 统计消费者] --> D
    P -->|302| V
~~~

| 模块 | 默认端口 | 职责 |
| --- | --- | --- |
| [gateway](gateway) | 8000 | 管理端路由、登录态校验、用户身份传递 |
| [admin](admin) | 8002 | 用户、分组与管理端接口 |
| [project](project) | 8001 | 短链生命周期、跳转、访问事件消费与统计查询 |

- **路由与缓存**　短链主表按 gid 分片。访问时先查 Redis，未命中时用布隆过滤器和空值缓存拦截无效短码。回源时加锁并再次检查缓存，按完整短链查路由表得到 gid，再定位主表。
- **访问统计**　请求线程记录访问时间和事件 ID。异步模式下，跳转只需等待消息发送结果，消费者在同一数据库事务里写入事件 ID 并更新统计。重复事件通过唯一约束识别。发送失败时仍优先保障跳转，统计可能缺失。
- **短链换组**　换组持写锁，统计持读锁。消费者写库前重新查询当前 gid，避免沿用消息产生时的旧分组。

关键实现见 [网关鉴权](gateway/src/main/java/com/beyond/shortlink/filter/TokenValidateGatewayFilterFactory.java)、[跳转与统计](project/src/main/java/com/beyond/shortlink/service/impl/ShortLinkServiceImpl.java) 和 [RocketMQ 消费者](project/src/main/java/com/beyond/shortlink/mq/consumer/RocketMqStatsConsumer.java)。

## 性能实测

本机 JMeter 30 线程访问同一条热缓存短链，每轮 3,000 次，重复三轮取中位数。地理位置查询使用本地 HTTP 模拟服务。

| 模式 | 突发跳转 QPS | P99 | 最后一次跳转后等待 PV 到齐 | 含落库的整批速度 |
| --- | ---: | ---: | ---: | ---: |
| 同步统计 | 216.98 | 154 ms | 0 s | 216.98 条/秒 |
| Redis Stream | 3,386.00 | 18 ms | 20.73 s | 138.70 条/秒 |
| RocketMQ | 3,537.74 | 15 ms | 12.36 s | 227.24 条/秒 |

异步化缩短了用户等待时间。评估持续承载能力时还要观察后台积压。另一组 30,000 个无效短码的配对测试中，开启布隆过滤器后，MySQL 路由表读取从 30,000 次降至 101 次。

![不同并发数下的跳转吞吐和 P99](docs/benchmark/redirect.png)

## 切换 Project 统计模式

| 模式 | 启动参数 |
| --- | --- |
| 同步 | `--short-link.stats.stream-enabled=false`，不启用 rocketmq Profile |
| Redis Stream | `--short-link.stats.stream-enabled=true`，不启用 rocketmq Profile |
| RocketMQ | `--spring.profiles.active=rocketmq --short-link.stats.stream-enabled=true` |

运行前配置 MySQL、Redis 和 Nacos。使用 RocketMQ 时还需准备 NameServer、Broker 和统计 Topic。切换模式前先确认旧队列积压已处理完毕。
