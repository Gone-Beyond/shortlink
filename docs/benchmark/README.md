# JMeter 压测复现

[性能报告](performance-test.md) · [逐轮数据](runs.csv) · [汇总](summary.csv)

在 jmeter 目录执行 python prepare.py 生成测试输入。脚本只生成本地 CSV 文件。使用 JDK 17 运行模拟服务，Fill.java 需使用 Project 的 Redisson 依赖。

## 本机重现实验

测试计划默认只访问 127.0.0.1 的 18001 端口。测试需要自行准备隔离的应用、Redis、MySQL 分表和异步队列。数据包不含账户凭据、生产配置或数据库内容。原开发环境不能直接使用这些计划。

1. 以提交 9c0583c 的 Project 为基础，使用独立副本。启动 support/Geo.java 提供本地地理位置响应，副本中 queryIpLocale 仅访问 http://127.0.0.1:19090/mock/ip。使用 support/redisson-lab.yaml 限制连接。关闭注册、SQL 输出。开启 KeepAlive，保持计划中两个重定向选项均关闭。
2. 在隔离库写入 gid 为 bench01 的 100 条有效路由，短码为 Bench001 至 Bench100，域名 127.0.0.1:18001，目标 https://example.invalid/bench。将对应 short-link:goto: 缓存全部预热。热链模型只使用 Bench001，多链模型使用每条 30 次、固定乱序的 multi.csv。
3. 同步组关闭 short-link.stats.stream-enabled。Stream 组开启它并禁用 rocketmq Profile。RocketMQ 组开启异步并激活 rocketmq Profile，配置独立 Topic 和消费组，保证测试开始时无积压。
4. 进入 jmeter 目录，使用 JMeter 5.6.3 非 GUI 模式。每轮使用唯一的 run 参数和输出文件名。10、30、50、100 线程分别配置 loops 为 300、100、60、30。多链组 30 线程。每种模式先做 10 线程每人 120 次预热，再按 10/30/50/100、100/50/30/10、30/100/10/50 顺序测试，每轮四档后补一组多链。每批完成都等待 PV 追平并对账。

~~~sh
jmeter -n -t hot.jmx -Jthreads=30 -Jloops=100 -Jrun=hot01 -l hot01.jtl
jmeter -n -t multi.jmx -Jthreads=30 -Jloops=100 -Jfile=multi.csv -Jrun=multi01 -l multi01.jtl
jmeter -n -t paced.jmx -Jthreads=10 -Jloops=1000 -Jrun=paced01 -l paced01.jtl
~~~

5. 无效链接对照只在隔离副本生效。用 support/Fill.java 预填同一 Redisson 过滤器。在副本的 contains 判断之前增加短路条件，只有测试头 X-Lab-Bloom 为 off 时跳过该判断。切勿将该实验开关部署到开发或线上服务。每次运行前只清除指定 CSV 中对应的测试空值键，记录 16 张路由表 COUNT_FETCH 差值。第一、三轮先开后关，第二轮相反。

~~~sh
jmeter -n -t miss-on.jmx -Jthreads=10 -Jloops=1000 -Jfile=absent1.csv -Jrun=on01 -l on01.jtl
jmeter -n -t miss-off.jmx -Jthreads=10 -Jloops=1000 -Jfile=absent1.csv -Jrun=off01 -l off01.jtl
~~~

本地原始工作目录中的控制脚本绑定本次机器的端口、路径、库名和测试资源。资料包用于复核数据及重建实验，未打包成通用的一键启动环境。
