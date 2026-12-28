-- 已有 uk_gid 的库无需重复执行。迁移前确认无 NULL、空白或重复 gid。
ALTER TABLE t_group
    MODIFY COLUMN gid VARCHAR(32) NOT NULL COMMENT '分组标识',
    ADD UNIQUE INDEX uk_gid (gid);
