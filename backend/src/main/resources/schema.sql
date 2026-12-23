CREATE TABLE IF NOT EXISTS knowledge_tree (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    student_id BIGINT NOT NULL DEFAULT 0,
    region VARCHAR(64) NOT NULL,
    city VARCHAR(64) NOT NULL DEFAULT '不限',
    grade VARCHAR(64) NOT NULL,
    semester VARCHAR(64) NOT NULL,
    subject VARCHAR(64) NOT NULL,
    edition VARCHAR(64) NOT NULL,
    year VARCHAR(64) NOT NULL,
    provider VARCHAR(64),
    model VARCHAR(128),
    content LONGTEXT NOT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    -- 每个学生一个学期的一门学科只保留一棵知识树
    CONSTRAINT uk_knowledge_tree_student UNIQUE (student_id, grade, semester, subject)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 用户账号表：管理员与学生的账号
CREATE TABLE IF NOT EXISTS app_user (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    username VARCHAR(64) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    role VARCHAR(16) NOT NULL DEFAULT 'STUDENT',
    display_name VARCHAR(64) NOT NULL DEFAULT '',
    grade VARCHAR(32) NOT NULL DEFAULT '',
    region VARCHAR(32) NOT NULL DEFAULT '',
    city VARCHAR(32) NOT NULL DEFAULT '',
    enabled TINYINT(1) NOT NULL DEFAULT 1,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    CONSTRAINT uk_app_user_username UNIQUE (username)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 知识树节点表：章/节/知识点统一层级模型，每个节点有全局稳定 ID 供批改结果关联
CREATE TABLE IF NOT EXISTS knowledge_node (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    tree_id BIGINT NOT NULL,
    student_id BIGINT NOT NULL,
    parent_id BIGINT NULL,
    node_type VARCHAR(16) NOT NULL COMMENT '节点类型：CHAPTER=单元/章节点，SECTION=小节节点，POINT=具体知识点',
    title VARCHAR(255) NOT NULL DEFAULT '',
    sort INT NOT NULL DEFAULT 0,
    payload JSON NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    KEY idx_knowledge_node_tree (tree_id),
    KEY idx_knowledge_node_student (student_id, node_type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 作业批改主表：一次批改（1~3 张图片）一条记录
CREATE TABLE IF NOT EXISTS homework_review (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    student_id BIGINT NOT NULL,
    provider VARCHAR(64),
    subject VARCHAR(64) NOT NULL DEFAULT '',
    grade VARCHAR(32) NOT NULL DEFAULT '',
    semester VARCHAR(32) NOT NULL DEFAULT '',
    note VARCHAR(500),
    linked TINYINT(1) NOT NULL DEFAULT 0,
    summary TEXT,
    image_count INT NOT NULL DEFAULT 1,
    right_count INT NOT NULL DEFAULT 0,
    wrong_count INT NOT NULL DEFAULT 0,
    unclear_count INT NOT NULL DEFAULT 0,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    KEY idx_homework_review_student (student_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 批改题目明细：单元/小节/知识点名称做快照，知识树被覆盖后历史仍可展示
CREATE TABLE IF NOT EXISTS homework_review_item (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    review_id BIGINT NOT NULL,
    seq INT NOT NULL,
    result VARCHAR(16) NOT NULL,
    question TEXT,
    student_answer VARCHAR(500) DEFAULT '',
    chapter_name VARCHAR(255) DEFAULT '',
    section_name VARCHAR(255) DEFAULT '',
    knowledge_names VARCHAR(500) DEFAULT '',
    explanation TEXT,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    KEY idx_review_item_review (review_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 批改题目 ↔ 知识树节点 多对多关联
CREATE TABLE IF NOT EXISTS review_item_node (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    review_id BIGINT NOT NULL,
    item_id BIGINT NOT NULL,
    node_id BIGINT NOT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    CONSTRAINT uk_review_item_node UNIQUE (item_id, node_id),
    KEY idx_review_item_node_review (review_id),
    KEY idx_review_item_node_node (node_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- ============ 兼容已有 knowledge_tree 表的迁移 ============

-- 补充 city 列（早期六维版本无此列）
SET @knowledge_tree_city_sql = (
    SELECT IF(
        EXISTS(
            SELECT 1 FROM information_schema.COLUMNS
            WHERE TABLE_SCHEMA = DATABASE()
              AND TABLE_NAME = 'knowledge_tree'
              AND COLUMN_NAME = 'city'
        ),
        'SELECT 1',
        'ALTER TABLE knowledge_tree ADD COLUMN city VARCHAR(64) NOT NULL DEFAULT ''不限'' AFTER region'
    )
);
PREPARE knowledge_tree_city_stmt FROM @knowledge_tree_city_sql;
EXECUTE knowledge_tree_city_stmt;
DEALLOCATE PREPARE knowledge_tree_city_stmt;

-- 补充 student_id 列（按学生隔离前的旧表无此列）
SET @knowledge_tree_student_col_sql = (
    SELECT IF(
        EXISTS(
            SELECT 1 FROM information_schema.COLUMNS
            WHERE TABLE_SCHEMA = DATABASE()
              AND TABLE_NAME = 'knowledge_tree'
              AND COLUMN_NAME = 'student_id'
        ),
        'SELECT 1',
        'ALTER TABLE knowledge_tree ADD COLUMN student_id BIGINT NOT NULL DEFAULT 0 AFTER id'
    )
);
PREPARE knowledge_tree_student_col_stmt FROM @knowledge_tree_student_col_sql;
EXECUTE knowledge_tree_student_col_stmt;
DEALLOCATE PREPARE knowledge_tree_student_col_stmt;

-- 历史重复数据清理：同一学生、年级、学期、学科只保留 id 最大（最新）的一条
DELETE FROM knowledge_tree
WHERE id NOT IN (
    SELECT keep_id FROM (
        SELECT MAX(id) AS keep_id
        FROM knowledge_tree
        GROUP BY student_id, grade, semester, subject
    ) knowledge_tree_keep
);

-- 删除旧的多维唯一索引（七维 / 八维版本）
SET @knowledge_tree_drop_old_index_sql = (
    SELECT IF(
        EXISTS(
            SELECT 1 FROM information_schema.STATISTICS
            WHERE TABLE_SCHEMA = DATABASE()
              AND TABLE_NAME = 'knowledge_tree'
              AND INDEX_NAME = 'uk_knowledge_tree_dimensions'
        ),
        'ALTER TABLE knowledge_tree DROP INDEX uk_knowledge_tree_dimensions',
        'SELECT 1'
    )
);
PREPARE knowledge_tree_drop_old_index_stmt FROM @knowledge_tree_drop_old_index_sql;
EXECUTE knowledge_tree_drop_old_index_stmt;
DEALLOCATE PREPARE knowledge_tree_drop_old_index_stmt;

-- 创建四维唯一索引（学生 + 年级 + 学期 + 学科）
SET @knowledge_tree_add_student_index_sql = (
    SELECT IF(
        EXISTS(
            SELECT 1 FROM information_schema.STATISTICS
            WHERE TABLE_SCHEMA = DATABASE()
              AND TABLE_NAME = 'knowledge_tree'
              AND INDEX_NAME = 'uk_knowledge_tree_student'
        ),
        'SELECT 1',
        'ALTER TABLE knowledge_tree ADD CONSTRAINT uk_knowledge_tree_student UNIQUE (student_id, grade, semester, subject)'
    )
);
PREPARE knowledge_tree_add_student_index_stmt FROM @knowledge_tree_add_student_index_sql;
EXECUTE knowledge_tree_add_student_index_stmt;
DEALLOCATE PREPARE knowledge_tree_add_student_index_stmt;

-- ============ 存量表统一补充 updated_at（创建时间 created_at 建表时已具备） ============

-- knowledge_node 补充 updated_at（重新生成时改过的节点自动刷新）
SET @knowledge_node_updated_col_sql = (
    SELECT IF(
        EXISTS(
            SELECT 1 FROM information_schema.COLUMNS
            WHERE TABLE_SCHEMA = DATABASE()
              AND TABLE_NAME = 'knowledge_node'
              AND COLUMN_NAME = 'updated_at'
        ),
        'SELECT 1',
        'ALTER TABLE knowledge_node ADD COLUMN updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) AFTER created_at'
    )
);
PREPARE knowledge_node_updated_col_stmt FROM @knowledge_node_updated_col_sql;
EXECUTE knowledge_node_updated_col_stmt;
DEALLOCATE PREPARE knowledge_node_updated_col_stmt;

-- app_user 补充 updated_at（改密码/资料更新时自动刷新）
SET @app_user_updated_col_sql = (
    SELECT IF(
        EXISTS(
            SELECT 1 FROM information_schema.COLUMNS
            WHERE TABLE_SCHEMA = DATABASE()
              AND TABLE_NAME = 'app_user'
              AND COLUMN_NAME = 'updated_at'
        ),
        'SELECT 1',
        'ALTER TABLE app_user ADD COLUMN updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) AFTER created_at'
    )
);
PREPARE app_user_updated_col_stmt FROM @app_user_updated_col_sql;
EXECUTE app_user_updated_col_stmt;
DEALLOCATE PREPARE app_user_updated_col_stmt;

-- homework_review 补充 updated_at
SET @homework_review_updated_col_sql = (
    SELECT IF(
        EXISTS(
            SELECT 1 FROM information_schema.COLUMNS
            WHERE TABLE_SCHEMA = DATABASE()
              AND TABLE_NAME = 'homework_review'
              AND COLUMN_NAME = 'updated_at'
        ),
        'SELECT 1',
        'ALTER TABLE homework_review ADD COLUMN updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) AFTER created_at'
    )
);
PREPARE homework_review_updated_col_stmt FROM @homework_review_updated_col_sql;
EXECUTE homework_review_updated_col_stmt;
DEALLOCATE PREPARE homework_review_updated_col_stmt;

-- homework_review_item 补充 updated_at
SET @homework_review_item_updated_col_sql = (
    SELECT IF(
        EXISTS(
            SELECT 1 FROM information_schema.COLUMNS
            WHERE TABLE_SCHEMA = DATABASE()
              AND TABLE_NAME = 'homework_review_item'
              AND COLUMN_NAME = 'updated_at'
        ),
        'SELECT 1',
        'ALTER TABLE homework_review_item ADD COLUMN updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) AFTER created_at'
    )
);
PREPARE homework_review_item_updated_col_stmt FROM @homework_review_item_updated_col_sql;
EXECUTE homework_review_item_updated_col_stmt;
DEALLOCATE PREPARE homework_review_item_updated_col_stmt;

-- review_item_node 补充 updated_at
SET @review_item_node_updated_col_sql = (
    SELECT IF(
        EXISTS(
            SELECT 1 FROM information_schema.COLUMNS
            WHERE TABLE_SCHEMA = DATABASE()
              AND TABLE_NAME = 'review_item_node'
              AND COLUMN_NAME = 'updated_at'
        ),
        'SELECT 1',
        'ALTER TABLE review_item_node ADD COLUMN updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) AFTER created_at'
    )
);
PREPARE review_item_node_updated_col_stmt FROM @review_item_node_updated_col_sql;
EXECUTE review_item_node_updated_col_stmt;
DEALLOCATE PREPARE review_item_node_updated_col_stmt;
