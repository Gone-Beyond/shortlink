CREATE TABLE IF NOT EXISTS t_link_stats_event (
                                                  event_id CHAR(36)
    CHARACTER SET ascii
    COLLATE ascii_bin
    NOT NULL COMMENT '访问事件唯一标识',

    created_at TIMESTAMP
    NOT NULL DEFAULT CURRENT_TIMESTAMP
    COMMENT '消费时间',

    PRIMARY KEY (event_id),

    KEY idx_event_created_at (created_at)

    ) ENGINE = InnoDB COMMENT = '短链接统计消息幂等记录表';