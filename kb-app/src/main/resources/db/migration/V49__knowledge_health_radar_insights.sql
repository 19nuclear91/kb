-- 用途：增加知识问题固定范围与人工主题事实，并为有界相似度扫描保存任务、固定来源和候选身份。
-- 不回填历史问题范围或主题，不复制文档正文、标题、片段或向量；本迁移由 kb-app 执行，不启动外部服务。

-- 全局主题使用稳定身份；名称规范化由应用执行，唯一约束同时覆盖启用和停用主题。
CREATE TABLE kb_knowledge_gap_topic (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name TEXT NOT NULL CHECK (char_length(name) BETWEEN 1 AND 64 AND name = btrim(name)),
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_by BIGINT NOT NULL REFERENCES sys_user (id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (name),
    CHECK (updated_at >= created_at)
);
COMMENT ON TABLE kb_knowledge_gap_topic IS '跨空间统一的知识问题主题目录；主题身份稳定，停用后保留历史分类';
COMMENT ON COLUMN kb_knowledge_gap_topic.id IS '主题稳定主键；停用或改名不改变该身份';
COMMENT ON COLUMN kb_knowledge_gap_topic.name IS '去首尾空白并经应用 NFC 规范化的全局唯一主题名称，最多64个 Unicode code point';
COMMENT ON COLUMN kb_knowledge_gap_topic.enabled IS '主题是否可供后续分类选择；FALSE表示停用，不删除既有分类';
COMMENT ON COLUMN kb_knowledge_gap_topic.version IS '主题目录乐观锁版本；每次有效目录变更递增';
COMMENT ON COLUMN kb_knowledge_gap_topic.created_by IS '首次创建该主题的用户ID；不代表当前维护者';
COMMENT ON COLUMN kb_knowledge_gap_topic.created_at IS '主题创建时间，带时区';
COMMENT ON COLUMN kb_knowledge_gap_topic.updated_at IS '主题最近一次目录变更时间，带时区';

-- 全局目录修订在每个首次成功的目录变更事务中递增，支持洞察响应标识目录快照。
CREATE TABLE kb_knowledge_gap_topic_catalog_state (
    id SMALLINT PRIMARY KEY CHECK (id = 1),
    revision BIGINT NOT NULL DEFAULT 0 CHECK (revision >= 0)
);
INSERT INTO kb_knowledge_gap_topic_catalog_state (id, revision) VALUES (1, 0);
COMMENT ON TABLE kb_knowledge_gap_topic_catalog_state IS '全局知识问题主题目录单行修订状态；目录变更与主题命令在同一事务递增';
COMMENT ON COLUMN kb_knowledge_gap_topic_catalog_state.id IS '单行状态固定标识，值恒为1';
COMMENT ON COLUMN kb_knowledge_gap_topic_catalog_state.revision IS '全局目录修订号；首次成功创建、改名或启停递增，重放不递增';

-- 问题范围只在创建时绑定；文档以后搬迁不改变问题的原空间归属。
ALTER TABLE kb_knowledge_gap
    ADD COLUMN space_id BIGINT REFERENCES kb_space (id),
    ADD COLUMN document_id BIGINT REFERENCES kb_document (id),
    ADD COLUMN current_topic_id BIGINT REFERENCES kb_knowledge_gap_topic (id),
    ADD COLUMN topic_revision BIGINT NOT NULL DEFAULT 0 CHECK (topic_revision >= 0),
    ADD CONSTRAINT ck_gap_document_requires_space CHECK (document_id IS NULL OR space_id IS NOT NULL);

COMMENT ON COLUMN kb_knowledge_gap.space_id IS '提问者提交时明确绑定的空间ID；为空表示未绑定，后续文档搬迁不改变此归属';
COMMENT ON COLUMN kb_knowledge_gap.document_id IS '提问者提交时可选绑定的文档身份；不保存标题、版本或正文快照';
COMMENT ON COLUMN kb_knowledge_gap.current_topic_id IS '受理或当前处理人员设置的可选主主题身份；为空表示未分类';
COMMENT ON COLUMN kb_knowledge_gap.topic_revision IS '独立于问题工作流版本的分类修订号；分类变化时递增';

CREATE INDEX idx_gap_space_created_topic
    ON kb_knowledge_gap (space_id, created_at, current_topic_id)
    WHERE space_id IS NOT NULL AND state <> 'WITHDRAWN';
CREATE INDEX idx_gap_document_scope
    ON kb_knowledge_gap (document_id, id DESC)
    WHERE document_id IS NOT NULL;

-- 分类历史仅保存主题身份、操作者和时间；不复制问题正文或工作流事件内容。
CREATE TABLE kb_knowledge_gap_topic_history (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    gap_id BIGINT NOT NULL REFERENCES kb_knowledge_gap (id),
    revision BIGINT NOT NULL CHECK (revision > 0),
    from_topic_id BIGINT REFERENCES kb_knowledge_gap_topic (id),
    to_topic_id BIGINT REFERENCES kb_knowledge_gap_topic (id),
    actor_user_id BIGINT NOT NULL REFERENCES sys_user (id),
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (gap_id, revision),
    CHECK (from_topic_id IS DISTINCT FROM to_topic_id)
);
COMMENT ON TABLE kb_knowledge_gap_topic_history IS '知识问题主主题的追加式分类历史；仅记录主题身份、操作者和服务端时间';
COMMENT ON COLUMN kb_knowledge_gap_topic_history.id IS '分类历史记录主键';
COMMENT ON COLUMN kb_knowledge_gap_topic_history.gap_id IS '发生分类变化的问题单ID';
COMMENT ON COLUMN kb_knowledge_gap_topic_history.revision IS '该问题单独立分类修订号，从1开始且单调递增';
COMMENT ON COLUMN kb_knowledge_gap_topic_history.from_topic_id IS '变化前的主题ID；首次分类时为空，取消分类时为原主题';
COMMENT ON COLUMN kb_knowledge_gap_topic_history.to_topic_id IS '变化后的主题ID；取消分类时为空';
COMMENT ON COLUMN kb_knowledge_gap_topic_history.actor_user_id IS '执行本次分类变化的合格用户ID';
COMMENT ON COLUMN kb_knowledge_gap_topic_history.occurred_at IS '服务端记录的分类变化时间，带时区';
CREATE INDEX idx_gap_topic_history_gap_revision
    ON kb_knowledge_gap_topic_history (gap_id, revision DESC);
CREATE TRIGGER trg_gap_topic_history_immutable
    BEFORE UPDATE OR DELETE ON kb_knowledge_gap_topic_history
    FOR EACH ROW EXECUTE FUNCTION reject_knowledge_gap_fact_mutation();

-- 主题目录命令只保存规范化载荷摘要和结果回执，不保存原始请求正文。
CREATE TABLE kb_knowledge_gap_topic_command (
    request_id TEXT PRIMARY KEY CHECK (char_length(request_id) BETWEEN 1 AND 128 AND request_id !~ '[[:cntrl:]]'),
    actor_user_id BIGINT NOT NULL REFERENCES sys_user (id),
    operation TEXT NOT NULL CHECK (operation IN ('CREATE', 'RENAME', 'ENABLE', 'DISABLE')),
    topic_id BIGINT REFERENCES kb_knowledge_gap_topic (id),
    expected_version BIGINT CHECK (expected_version >= 0),
    input_digest CHAR(64) NOT NULL CHECK (input_digest ~ '^[0-9a-f]{64}$'),
    result_topic_id BIGINT NOT NULL REFERENCES kb_knowledge_gap_topic (id),
    result_version BIGINT NOT NULL CHECK (result_version >= 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    CHECK ((operation = 'CREATE' AND topic_id IS NULL AND expected_version IS NULL)
        OR (operation <> 'CREATE' AND topic_id IS NOT NULL AND expected_version IS NOT NULL)),
    CHECK (operation = 'CREATE' OR result_topic_id = topic_id)
);
COMMENT ON TABLE kb_knowledge_gap_topic_command IS '全局主题目录写入的不可变幂等命令回执；不保存原始名称载荷';
COMMENT ON COLUMN kb_knowledge_gap_topic_command.request_id IS '调用方请求标识；相同标识只能绑定一次规范化载荷';
COMMENT ON COLUMN kb_knowledge_gap_topic_command.actor_user_id IS '发起目录写入的用户ID';
COMMENT ON COLUMN kb_knowledge_gap_topic_command.operation IS '目录操作：CREATE创建、RENAME改名、ENABLE启用、DISABLE停用';
COMMENT ON COLUMN kb_knowledge_gap_topic_command.topic_id IS '目录变更前的目标主题ID；CREATE时为空';
COMMENT ON COLUMN kb_knowledge_gap_topic_command.expected_version IS '更新既有主题时客户端预期版本；CREATE时为空';
COMMENT ON COLUMN kb_knowledge_gap_topic_command.input_digest IS '规范化命令载荷的SHA-256小写十六进制摘要';
COMMENT ON COLUMN kb_knowledge_gap_topic_command.result_topic_id IS '命令成功后的稳定主题身份';
COMMENT ON COLUMN kb_knowledge_gap_topic_command.result_version IS '命令成功后的主题目录版本';
COMMENT ON COLUMN kb_knowledge_gap_topic_command.created_at IS '目录命令成功回执创建时间，带时区';
CREATE TRIGGER trg_gap_topic_command_immutable
    BEFORE UPDATE OR DELETE ON kb_knowledge_gap_topic_command
    FOR EACH ROW EXECUTE FUNCTION reject_knowledge_gap_fact_mutation();

-- 分类命令以独立 topic revision 幂等；可成功保持未分类，故结果主题允许为空。
CREATE TABLE kb_knowledge_gap_classification_command (
    request_id TEXT PRIMARY KEY CHECK (char_length(request_id) BETWEEN 1 AND 128 AND request_id !~ '[[:cntrl:]]'),
    actor_user_id BIGINT NOT NULL REFERENCES sys_user (id),
    gap_id BIGINT NOT NULL REFERENCES kb_knowledge_gap (id),
    expected_topic_revision BIGINT NOT NULL CHECK (expected_topic_revision >= 0),
    input_digest CHAR(64) NOT NULL CHECK (input_digest ~ '^[0-9a-f]{64}$'),
    result_topic_id BIGINT REFERENCES kb_knowledge_gap_topic (id),
    result_topic_revision BIGINT NOT NULL CHECK (result_topic_revision >= 0),
    changed BOOLEAN NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    CHECK (result_topic_revision = expected_topic_revision + CASE WHEN changed THEN 1 ELSE 0 END)
);
COMMENT ON TABLE kb_knowledge_gap_classification_command IS '问题主主题分类的不可变幂等回执；独立于工作流命令和正文';
COMMENT ON COLUMN kb_knowledge_gap_classification_command.request_id IS '调用方请求标识；相同标识只能绑定一次分类意图';
COMMENT ON COLUMN kb_knowledge_gap_classification_command.actor_user_id IS '执行分类命令的合格用户ID';
COMMENT ON COLUMN kb_knowledge_gap_classification_command.gap_id IS '被分类的问题单ID';
COMMENT ON COLUMN kb_knowledge_gap_classification_command.expected_topic_revision IS '分类命令提交时预期的独立主题修订号';
COMMENT ON COLUMN kb_knowledge_gap_classification_command.input_digest IS '规范化分类载荷的SHA-256小写十六进制摘要';
COMMENT ON COLUMN kb_knowledge_gap_classification_command.result_topic_id IS '命令成功后的主主题ID；为空表示成功保持或改为未分类';
COMMENT ON COLUMN kb_knowledge_gap_classification_command.result_topic_revision IS '命令成功后的独立主题修订号';
COMMENT ON COLUMN kb_knowledge_gap_classification_command.changed IS '本命令是否实际改变主题；变化时修订号恰好递增一次';
COMMENT ON COLUMN kb_knowledge_gap_classification_command.created_at IS '分类命令成功回执创建时间，带时区';
CREATE TRIGGER trg_gap_classification_command_immutable
    BEFORE UPDATE OR DELETE ON kb_knowledge_gap_classification_command
    FOR EACH ROW EXECUTE FUNCTION reject_knowledge_gap_fact_mutation();

-- 扫描任务固定阈值、容量和 profile/epoch；运行态租约由 app 有界执行器领取。
CREATE TABLE kb_health_scan (
    scan_id UUID PRIMARY KEY,
    request_id UUID NOT NULL UNIQUE,
    initiator_user_id BIGINT NOT NULL REFERENCES sys_user (id),
    initiator_auth_epoch BIGINT NOT NULL CHECK (initiator_auth_epoch > 0),
    space_id BIGINT NOT NULL REFERENCES kb_space (id),
    embedding_profile_id TEXT NOT NULL REFERENCES kb_embedding_profile (profile_id),
    embedding_epoch BIGINT NOT NULL CHECK (embedding_epoch >= 0),
    config_fingerprint CHAR(64) NOT NULL CHECK (config_fingerprint ~ '^[0-9a-f]{64}$'),
    min_cosine_similarity DOUBLE PRECISION NOT NULL CHECK (min_cosine_similarity > 0 AND min_cosine_similarity <= 1),
    source_limit INTEGER NOT NULL CHECK (source_limit > 0),
    chunk_limit INTEGER NOT NULL CHECK (chunk_limit > 0),
    neighbors_per_source INTEGER NOT NULL CHECK (neighbors_per_source > 0),
    candidate_limit INTEGER NOT NULL CHECK (candidate_limit > 0),
    state TEXT NOT NULL CHECK (state IN ('QUEUED', 'RUNNING', 'SUCCEEDED', 'FAILED', 'CANCELLED')),
    result_current BOOLEAN NOT NULL DEFAULT FALSE,
    claim_token BIGINT NOT NULL DEFAULT 0 CHECK (claim_token >= 0),
    lease_owner UUID,
    lease_until TIMESTAMPTZ,
    attempts INTEGER NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    deadline_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    started_at TIMESTAMPTZ,
    finished_at TIMESTAMPTZ,
    UNIQUE (scan_id, space_id),
    CHECK ((lease_owner IS NULL) = (lease_until IS NULL)),
    CHECK ((state = 'RUNNING') = (lease_owner IS NOT NULL)),
    CHECK ((state IN ('QUEUED', 'RUNNING')) = (finished_at IS NULL)),
    CHECK (state <> 'RUNNING' OR started_at IS NOT NULL),
    CHECK (result_current = FALSE OR state = 'SUCCEEDED'),
    CHECK (started_at IS NULL OR started_at >= created_at),
    CHECK (finished_at IS NULL OR finished_at >= COALESCE(started_at, created_at)),
    CHECK (deadline_at > created_at)
);
COMMENT ON TABLE kb_health_scan IS '单空间有界相似度扫描任务；保存固定来源运行身份和最新成功结果状态，不保存文档内容';
COMMENT ON COLUMN kb_health_scan.scan_id IS '扫描任务稳定UUID主键';
COMMENT ON COLUMN kb_health_scan.request_id IS '调用方扫描请求UUID；用于创建命令幂等';
COMMENT ON COLUMN kb_health_scan.initiator_user_id IS '发起扫描的用户ID；每批执行须重新核验其当前资格';
COMMENT ON COLUMN kb_health_scan.initiator_auth_epoch IS '发起时身份认证代次；身份变化后不得继续扫描';
COMMENT ON COLUMN kb_health_scan.space_id IS '本次扫描固定所属空间ID';
COMMENT ON COLUMN kb_health_scan.embedding_profile_id IS '受理时激活的非本地向量 profile 身份';
COMMENT ON COLUMN kb_health_scan.embedding_epoch IS '受理时向量索引代次；执行期间必须保持匹配';
COMMENT ON COLUMN kb_health_scan.config_fingerprint IS '扫描容量、阈值及算法配置的SHA-256摘要';
COMMENT ON COLUMN kb_health_scan.min_cosine_similarity IS '本次扫描固定最小余弦相似度，范围为大于0且不超过1';
COMMENT ON COLUMN kb_health_scan.source_limit IS '本次扫描最多固定的来源文档数';
COMMENT ON COLUMN kb_health_scan.chunk_limit IS '本次扫描最多读取的索引分块数';
COMMENT ON COLUMN kb_health_scan.neighbors_per_source IS '每个来源最多读取的近邻分块数';
COMMENT ON COLUMN kb_health_scan.candidate_limit IS '本次扫描最多发布的候选文档对数';
COMMENT ON COLUMN kb_health_scan.state IS '任务状态：QUEUED排队、RUNNING运行、SUCCEEDED成功、FAILED失败、CANCELLED取消';
COMMENT ON COLUMN kb_health_scan.result_current IS '该成功扫描是否为本空间当前候选结果；每空间最多一个';
COMMENT ON COLUMN kb_health_scan.claim_token IS '每次领取递增的栅栏令牌，阻止失租执行者迟到提交';
COMMENT ON COLUMN kb_health_scan.lease_owner IS '当前执行租约持有者UUID；非运行任务为空';
COMMENT ON COLUMN kb_health_scan.lease_until IS '当前执行租约到期时间；非运行任务为空';
COMMENT ON COLUMN kb_health_scan.attempts IS '本任务已领取执行次数';
COMMENT ON COLUMN kb_health_scan.deadline_at IS '本次扫描的绝对完成期限，带时区';
COMMENT ON COLUMN kb_health_scan.created_at IS '扫描受理时间，带时区';
COMMENT ON COLUMN kb_health_scan.started_at IS '首次开始执行时间；未启动时为空';
COMMENT ON COLUMN kb_health_scan.finished_at IS '扫描成功、失败或取消的终态时间；活动任务为空';
CREATE UNIQUE INDEX uq_health_scan_active_space
    ON kb_health_scan (space_id) WHERE state IN ('QUEUED', 'RUNNING');
CREATE UNIQUE INDEX uq_health_scan_current_result_space
    ON kb_health_scan (space_id) WHERE result_current;
CREATE INDEX idx_health_scan_claim
    ON kb_health_scan (state, lease_until, created_at, scan_id) WHERE state IN ('QUEUED', 'RUNNING');

-- 来源行只冻结文档及版本身份；扫描空间由复合外键固定，正文仍由原文档系统按权限读取。
CREATE TABLE kb_health_scan_source (
    scan_id UUID NOT NULL,
    space_id BIGINT NOT NULL,
    document_id BIGINT NOT NULL,
    version_id BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (scan_id, document_id),
    UNIQUE (scan_id, space_id, document_id, version_id),
    FOREIGN KEY (scan_id, space_id) REFERENCES kb_health_scan (scan_id, space_id) ON DELETE CASCADE,
    FOREIGN KEY (version_id, document_id) REFERENCES kb_document_version (id, doc_id)
);
COMMENT ON TABLE kb_health_scan_source IS '扫描受理时可读、已发布且已索引来源的固定文档/版本身份集合；不含标题或正文';
COMMENT ON COLUMN kb_health_scan_source.scan_id IS '所属扫描任务UUID';
COMMENT ON COLUMN kb_health_scan_source.space_id IS '受理时固定空间ID；空间变更不得重写来源范围';
COMMENT ON COLUMN kb_health_scan_source.document_id IS '扫描来源文档身份';
COMMENT ON COLUMN kb_health_scan_source.version_id IS '扫描来源固定文档版本身份；不得自动切换到新版';
COMMENT ON COLUMN kb_health_scan_source.created_at IS '来源身份快照登记时间，带时区';
CREATE INDEX idx_health_scan_source_version
    ON kb_health_scan_source (scan_id, version_id, document_id);

-- 候选仅保存固定来源对及确定排序，不存相似度分数、正文、片段或模型输出。
CREATE TABLE kb_health_scan_candidate (
    scan_id UUID NOT NULL,
    space_id BIGINT NOT NULL,
    left_document_id BIGINT NOT NULL,
    left_version_id BIGINT NOT NULL,
    right_document_id BIGINT NOT NULL,
    right_version_id BIGINT NOT NULL,
    sort_order INTEGER NOT NULL CHECK (sort_order > 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (scan_id, left_document_id, right_document_id),
    UNIQUE (scan_id, sort_order),
    CHECK (left_document_id < right_document_id),
    FOREIGN KEY (scan_id, space_id) REFERENCES kb_health_scan (scan_id, space_id) ON DELETE CASCADE,
    FOREIGN KEY (scan_id, space_id, left_document_id, left_version_id)
        REFERENCES kb_health_scan_source (scan_id, space_id, document_id, version_id) ON DELETE CASCADE,
    FOREIGN KEY (scan_id, space_id, right_document_id, right_version_id)
        REFERENCES kb_health_scan_source (scan_id, space_id, document_id, version_id) ON DELETE CASCADE
);
COMMENT ON TABLE kb_health_scan_candidate IS '同空间扫描候选文档对；仅保存双方固定版本身份和确定顺序，不表达自动结论';
COMMENT ON COLUMN kb_health_scan_candidate.scan_id IS '生成该候选对的扫描任务UUID';
COMMENT ON COLUMN kb_health_scan_candidate.space_id IS '候选对所属固定空间ID';
COMMENT ON COLUMN kb_health_scan_candidate.left_document_id IS '按文档身份排序后的较小文档ID';
COMMENT ON COLUMN kb_health_scan_candidate.left_version_id IS '左侧候选文档在扫描时固定的版本ID';
COMMENT ON COLUMN kb_health_scan_candidate.right_document_id IS '按文档身份排序后的较大文档ID';
COMMENT ON COLUMN kb_health_scan_candidate.right_version_id IS '右侧候选文档在扫描时固定的版本ID';
COMMENT ON COLUMN kb_health_scan_candidate.sort_order IS '扫描结果内确定性展示顺序，从1开始；不代表公开相似度分数';
COMMENT ON COLUMN kb_health_scan_candidate.created_at IS '候选身份写入时间，带时区';
CREATE INDEX idx_health_scan_candidate_page
    ON kb_health_scan_candidate (scan_id, sort_order);

-- 固定问题提交范围，允许文档在后续搬迁；拒绝任何直接改写原空间/文档身份的更新。
CREATE OR REPLACE FUNCTION protect_knowledge_gap() RETURNS TRIGGER AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'knowledge gap records are retained';
    END IF;
    IF (NEW.id, NEW.reporter_user_id, NEW.category, NEW.source, NEW.description, NEW.consent_version,
        NEW.space_id, NEW.document_id, NEW.pending_solution_kind, NEW.queue_event_is_queue, NEW.created_at)
        IS DISTINCT FROM (OLD.id, OLD.reporter_user_id, OLD.category, OLD.source, OLD.description, OLD.consent_version,
        OLD.space_id, OLD.document_id, OLD.pending_solution_kind, OLD.queue_event_is_queue, OLD.created_at) THEN
        RAISE EXCEPTION 'knowledge gap origin is immutable';
    END IF;
    IF OLD.state IN ('RESOLVED', 'CLOSED', 'WITHDRAWN') THEN
        RAISE EXCEPTION 'terminal knowledge gap cannot change';
    END IF;
    IF NEW.version = OLD.version + 1 THEN
        IF NEW.current_topic_id IS DISTINCT FROM OLD.current_topic_id
            OR NEW.topic_revision <> OLD.topic_revision THEN
            RAISE EXCEPTION 'workflow changes cannot alter topic classification';
        END IF;
        IF NEW.assignee_user_id IS NOT NULL AND NEW.assignee_user_id IS DISTINCT FROM OLD.assignee_user_id THEN
            IF NEW.assignment_epoch <> OLD.assignment_epoch + 1 THEN
                RAISE EXCEPTION 'knowledge gap reassignment must advance epoch';
            END IF;
        ELSIF NEW.assignment_epoch <> OLD.assignment_epoch THEN
            RAISE EXCEPTION 'knowledge gap assignment epoch is immutable without reassignment';
        END IF;
        RETURN NEW;
    END IF;
    IF NEW.version = OLD.version AND NEW.topic_revision = OLD.topic_revision + 1
        AND NEW.current_topic_id IS DISTINCT FROM OLD.current_topic_id
        AND (NEW.state, NEW.assignee_user_id, NEW.assignment_epoch, NEW.pending_solution_id,
             NEW.queue_event_id, NEW.updated_at)
            IS NOT DISTINCT FROM
            (OLD.state, OLD.assignee_user_id, OLD.assignment_epoch, OLD.pending_solution_id,
             OLD.queue_event_id, OLD.updated_at) THEN
        RETURN NEW;
    END IF;
    RAISE EXCEPTION 'knowledge gap update must advance workflow or topic revision exactly once';
END;
$$ LANGUAGE plpgsql;

-- 迁移时只向已存在的 ROLE_ADMIN 一次性绑定新权限；部署前须排空不识别新权限 code 的旧 app。
-- 空库引导通过服务端完整 Permission 目录授权；后续启动不补回已撤销的绑定。
INSERT INTO sys_role_permission (role_id, permission)
SELECT r.id, p.permission
FROM sys_role r
CROSS JOIN (VALUES ('knowledge:gap:topic:manage'), ('knowledge:health:scan')) AS p(permission)
WHERE r.code = 'ROLE_ADMIN'
ON CONFLICT (role_id, permission) DO NOTHING;
