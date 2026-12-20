-- F-12：按提交位置反查标准答案固定依据；升级期间排空发布、更正及卡片写入。
-- 单例分界只取一次。空库上限为零，恢复执行沿用原位置和上限。
CREATE TABLE kb_answer_card_impact_bootstrap (
    run_id bigint PRIMARY KEY CHECK (run_id = 1),
    cut bigint NOT NULL,
    ceiling bigint NOT NULL,
    cursor_id bigint NOT NULL DEFAULT 0,
    phase text NOT NULL DEFAULT 'SCANNING' CHECK (phase IN ('SCANNING','SUMMARIZING','DONE')),
    discovery_failed boolean NOT NULL DEFAULT false,
    summary_failed boolean NOT NULL DEFAULT false,
    progressed_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
COMMENT ON TABLE kb_answer_card_impact_bootstrap IS '答案卡存量扫描和汇总登记的唯一批次';
COMMENT ON COLUMN kb_answer_card_impact_bootstrap.run_id IS '本次迁移的固定批次1';
COMMENT ON COLUMN kb_answer_card_impact_bootstrap.cut IS '迁移时最后提交的知识顺序位置';
COMMENT ON COLUMN kb_answer_card_impact_bootstrap.ceiling IS '存量卡片标识上限，空库为0';
COMMENT ON COLUMN kb_answer_card_impact_bootstrap.cursor_id IS '扫描时为卡片游标，汇总时为待办游标，0为起点';
COMMENT ON COLUMN kb_answer_card_impact_bootstrap.phase IS 'SCANNING核对、SUMMARIZING登记汇总、DONE登记完成';
COMMENT ON COLUMN kb_answer_card_impact_bootstrap.discovery_failed IS '存量发现是否有未解决失败，成功续跑后清除';
COMMENT ON COLUMN kb_answer_card_impact_bootstrap.summary_failed IS '汇总登记是否有未解决失败，成功续跑后清除';
COMMENT ON COLUMN kb_answer_card_impact_bootstrap.progressed_at IS '最近推进时间，带时区';
INSERT INTO kb_answer_card_impact_bootstrap(run_id,cut,ceiling)
VALUES (1,(SELECT position FROM kb_knowledge_order WHERE singleton AND protocol_version=1 FOR UPDATE),
        COALESCE((SELECT max(id) FROM kb_answer_card),0));

-- 每个文档只保存分界后的首次换版前值，空指针也是明确的前值。
CREATE TABLE kb_answer_card_impact_baseline (
    document_id bigint PRIMARY KEY,
    version_id bigint,
    FOREIGN KEY (version_id,document_id) REFERENCES kb_document_version(id,doc_id)
);
COMMENT ON TABLE kb_answer_card_impact_baseline IS '初始化分界时的文档发布指针';
COMMENT ON COLUMN kb_answer_card_impact_baseline.document_id IS '首次换版的来源文档标识';
COMMENT ON COLUMN kb_answer_card_impact_baseline.version_id IS '分界时发布版本标识，空为尚未发布';
CREATE TRIGGER impact_baseline_fixed BEFORE UPDATE OR DELETE ON kb_answer_card_impact_baseline
    FOR EACH ROW EXECUTE FUNCTION reject_answer_card_fact_mutation();
CREATE FUNCTION kb_impact_baseline() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF EXISTS (SELECT 1 FROM kb_answer_card_impact_bootstrap WHERE phase='SCANNING') THEN
        INSERT INTO kb_answer_card_impact_baseline VALUES (OLD.id,OLD.current_version_id) ON CONFLICT DO NOTHING;
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER impact_capture_previous AFTER UPDATE OF current_version_id ON kb_document
    FOR EACH ROW WHEN (OLD.current_version_id IS DISTINCT FROM NEW.current_version_id) EXECUTE FUNCTION kb_impact_baseline();

-- 统一发布与日期更正身份；同一来源只入账一次，不保存正文或原因。
CREATE TABLE kb_answer_card_impact_event (
    position bigint PRIMARY KEY CHECK (position>0),
    publication_id uuid UNIQUE REFERENCES kb_knowledge_publication(event_id),
    correction_id bigint UNIQUE REFERENCES kb_document_applicability_change(id),
    document_id bigint NOT NULL,
    version_id bigint NOT NULL,
    applicability bigint NOT NULL CHECK (applicability>=0),
    occurred_at timestamptz NOT NULL,
    CHECK (num_nonnulls(publication_id,correction_id)=1 AND (correction_id IS NULL OR applicability>0)),
    FOREIGN KEY (version_id,document_id) REFERENCES kb_document_version(id,doc_id)
);
COMMENT ON TABLE kb_answer_card_impact_event IS '已提交的文档换版或适用期更正事实';
COMMENT ON COLUMN kb_answer_card_impact_event.position IS '关联知识事务顺序位置';
COMMENT ON COLUMN kb_answer_card_impact_event.publication_id IS '正式发布来源事件UUID，仅换版非空';
COMMENT ON COLUMN kb_answer_card_impact_event.correction_id IS '适用期更正历史标识，仅日期更正非空';
COMMENT ON COLUMN kb_answer_card_impact_event.document_id IS '发生变更的文档标识';
COMMENT ON COLUMN kb_answer_card_impact_event.version_id IS '新发布或被更正的固定版本标识';
COMMENT ON COLUMN kb_answer_card_impact_event.applicability IS '当时适用期修订号，更正前为该值减1';
COMMENT ON COLUMN kb_answer_card_impact_event.occurred_at IS '来源事实发生时间，带时区';
CREATE INDEX impact_event_version ON kb_answer_card_impact_event(version_id,position);
-- 同一固定版本的每次可见适用期更正唯一，用下一次更正的前值还原结案日期。
CREATE UNIQUE INDEX impact_correction_revision ON kb_answer_card_impact_event(version_id,applicability) WHERE correction_id IS NOT NULL;
CREATE TRIGGER impact_event_fixed BEFORE UPDATE OR DELETE ON kb_answer_card_impact_event
    FOR EACH ROW EXECUTE FUNCTION reject_answer_card_fact_mutation();

-- 事件反查与单卡初始化使用同一套租约字段；初始化项的身份由卡片唯一确定。
CREATE TABLE kb_answer_card_impact_work (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_position bigint UNIQUE REFERENCES kb_answer_card_impact_event(position),
    card_id bigint UNIQUE REFERENCES kb_answer_card(id),
    after_revision_id bigint NOT NULL DEFAULT 0 CHECK (after_revision_id>=0),
    owner_id text,
    claim_token bigint NOT NULL DEFAULT 0,
    due_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    attempts int NOT NULL DEFAULT 0,
    error_class text CHECK (error_class IN ('ANALYSIS_FAILED','CARD_CHECK_FAILED')),
    takeovers int NOT NULL DEFAULT 0,
    finished_at timestamptz,
    CHECK (num_nonnulls(event_position,card_id)=1)
);
COMMENT ON TABLE kb_answer_card_impact_work IS '来源分析工作和逐卡初始化项，完成后保留去重证据';
COMMENT ON COLUMN kb_answer_card_impact_work.id IS '内部工作标识';
COMMENT ON COLUMN kb_answer_card_impact_work.event_position IS '实时事件位置，初始化时为空';
COMMENT ON COLUMN kb_answer_card_impact_work.card_id IS '唯一批次的存量卡片标识，实时工作为空';
COMMENT ON COLUMN kb_answer_card_impact_work.after_revision_id IS '实时事件已完成批次的最后一个原发布修订ID，0为起点';
COMMENT ON COLUMN kb_answer_card_impact_work.owner_id IS '当前领取实例标识，空为未领取';
COMMENT ON COLUMN kb_answer_card_impact_work.claim_token IS '每次领取递增的租约代次';
COMMENT ON COLUMN kb_answer_card_impact_work.due_at IS '下次领取时间或租约截止时间，带时区';
COMMENT ON COLUMN kb_answer_card_impact_work.created_at IS '登记工作时间，带时区';
COMMENT ON COLUMN kb_answer_card_impact_work.attempts IS '连续失败次数，推进后清零';
COMMENT ON COLUMN kb_answer_card_impact_work.error_class IS 'ANALYSIS_FAILED实时分析失败、CARD_CHECK_FAILED存量核对失败；无失败为空，不保存异常原文';
COMMENT ON COLUMN kb_answer_card_impact_work.takeovers IS '过期且仍有领取者的租约被接管次数';
COMMENT ON COLUMN kb_answer_card_impact_work.finished_at IS '完成时间，带时区，空为待处理';
CREATE INDEX impact_work_due ON kb_answer_card_impact_work((card_id IS NULL),due_at,id) WHERE finished_at IS NULL;

-- 发布沿用已有位置。日期写入已持有固定版本锁，历史插入发生在修订递增之后。
CREATE FUNCTION kb_capture_card_impact() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    p bigint;
BEGIN
    IF TG_TABLE_NAME='kb_knowledge_publication' THEN
        p := NEW.position;
        INSERT INTO kb_answer_card_impact_event(position,publication_id,document_id,version_id,applicability,occurred_at)
        VALUES (p,NEW.event_id,NEW.document_id,NEW.version_id,
                COALESCE((SELECT applicability_version FROM kb_document_version_applicability WHERE version_id=NEW.version_id),0),NEW.published_at);
    ELSE
        SELECT k.position INTO STRICT p FROM kb_knowledge_next_order() k;
        INSERT INTO kb_answer_card_impact_event(position,correction_id,document_id,version_id,applicability,occurred_at)
        VALUES (p,NEW.id,NEW.doc_id,NEW.version_id,
                (SELECT applicability_version FROM kb_document_version_applicability WHERE version_id=NEW.version_id AND doc_id=NEW.doc_id),NEW.changed_at);
    END IF;
    INSERT INTO kb_answer_card_impact_work(event_position) VALUES (p);
    RETURN NEW;
END $$;
CREATE TRIGGER impact_publication AFTER INSERT ON kb_knowledge_publication
    FOR EACH ROW EXECUTE FUNCTION kb_capture_card_impact();
CREATE TRIGGER impact_correction AFTER INSERT ON kb_document_applicability_change
    FOR EACH ROW WHEN (NEW.visible_to_readers) EXECUTE FUNCTION kb_capture_card_impact();

-- 使用原卡片并发版本排序；批准行同时界定前后修订的事件区间。
CREATE TABLE kb_answer_card_impact_action (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    card_id bigint NOT NULL REFERENCES kb_answer_card(id),
    card_version bigint NOT NULL,
    base_revision_id bigint,
    branch_id bigint,
    revision_id bigint,
    review_id bigint REFERENCES kb_answer_card_review(id),
    kind text NOT NULL CHECK (kind IN ('DRAFT','IN_REVIEW','APPROVED','REJECTED','WITHDRAWN','ASSIGNED')),
    responsible_id bigint REFERENCES sys_user(id),
    source_cut bigint NOT NULL,
    occurred_at timestamptz NOT NULL,
    UNIQUE (card_id,card_version),
    FOREIGN KEY (base_revision_id,card_id) REFERENCES kb_answer_card_revision(id,card_id),
    FOREIGN KEY (branch_id,card_id) REFERENCES kb_answer_card_branch(id,card_id),
    FOREIGN KEY (revision_id,card_id) REFERENCES kb_answer_card_revision(id,card_id),
    CHECK (kind NOT IN ('IN_REVIEW','APPROVED','REJECTED','WITHDRAWN') OR (review_id IS NOT NULL AND revision_id IS NOT NULL)),
    CHECK (kind<>'ASSIGNED' OR responsible_id IS NOT NULL)
);
COMMENT ON TABLE kb_answer_card_impact_action IS '来源变更期间卡片的已提交动作，可追溯建单前的修订';
COMMENT ON COLUMN kb_answer_card_impact_action.id IS '动作历史标识';
COMMENT ON COLUMN kb_answer_card_impact_action.card_id IS '关联卡片标识';
COMMENT ON COLUMN kb_answer_card_impact_action.card_version IS '操作后并发版本，改派时为任职代次';
COMMENT ON COLUMN kb_answer_card_impact_action.base_revision_id IS '操作前的发布修订标识，首发前为空';
COMMENT ON COLUMN kb_answer_card_impact_action.branch_id IS '操作涉及的草稿分支标识，改派时为空';
COMMENT ON COLUMN kb_answer_card_impact_action.revision_id IS '操作修订标识，关联精确草稿分支';
COMMENT ON COLUMN kb_answer_card_impact_action.review_id IS '送审或决定的审核轮次标识';
COMMENT ON COLUMN kb_answer_card_impact_action.kind IS 'DRAFT保存、IN_REVIEW送审、APPROVED批准、REJECTED驳回、WITHDRAWN撤回、ASSIGNED换人';
COMMENT ON COLUMN kb_answer_card_impact_action.responsible_id IS '操作后的责任人标识';
COMMENT ON COLUMN kb_answer_card_impact_action.source_cut IS '锁定卡片及来源后已提交的最大知识位置';
COMMENT ON COLUMN kb_answer_card_impact_action.occurred_at IS '卡片命令执行时间，带时区';
CREATE TRIGGER impact_action_fixed BEFORE UPDATE OR DELETE ON kb_answer_card_impact_action
    FOR EACH ROW EXECUTE FUNCTION reject_answer_card_fact_mutation();
CREATE FUNCTION kb_guard_impact_action() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP<>'INSERT' THEN RAISE EXCEPTION 'immutable impact action'; END IF;
    IF NEW.review_id IS NOT NULL AND NOT EXISTS (
        SELECT 1 FROM kb_answer_card_review review WHERE review.id=NEW.review_id
            AND review.card_id=NEW.card_id AND review.revision_id=NEW.revision_id
            AND review.branch_id=NEW.branch_id) THEN
        RAISE EXCEPTION 'impact action review mismatch';
    END IF;
    IF NEW.kind='APPROVED' AND NOT EXISTS (
        SELECT 1 FROM kb_answer_card_review review JOIN kb_answer_card card
            ON card.id=review.card_id AND card.published_revision_id=review.revision_id
        JOIN kb_answer_card_stewardship st ON st.card_id=card.id AND st.responsible_user_id=NEW.responsible_id
        WHERE review.id=NEW.review_id AND review.card_id=NEW.card_id AND review.state='APPROVED'
            AND NEW.base_revision_id IS DISTINCT FROM review.revision_id
            AND NEW.card_version=card.card_version
            AND review.decided_at=NEW.occurred_at AND card.id=NEW.card_id) THEN
        RAISE EXCEPTION 'impact approval action mismatch';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER impact_action_guard BEFORE INSERT ON kb_answer_card_impact_action
    FOR EACH ROW EXECUTE FUNCTION kb_guard_impact_action();
CREATE UNIQUE INDEX impact_approval ON kb_answer_card_impact_action(revision_id) WHERE kind='APPROVED';
CREATE INDEX impact_action_base ON kb_answer_card_impact_action(base_revision_id,source_cut);
CREATE INDEX impact_source_scan ON kb_answer_card_source(document_id,revision_id);

-- 每个发布修订至多一次复核，每张卡片至多一个活动待办。
CREATE TABLE kb_answer_card_impact_task (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    card_id bigint NOT NULL REFERENCES kb_answer_card(id),
    base_revision_id bigint NOT NULL UNIQUE,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    tenure bigint NOT NULL DEFAULT 0,
    signal bigint NOT NULL DEFAULT 0,
    blocker text CHECK (blocker IN ('NEEDS_REASSIGN','ARCHIVED','NO_SOURCE')),
    block_epoch bigint NOT NULL DEFAULT 0,
    checked_at timestamptz,
    reassign_cursor bigint NOT NULL DEFAULT 0 CHECK (reassign_cursor>=0),
    reassign_complete boolean NOT NULL DEFAULT true,
    completed_at timestamptz,
    completed_by bigint REFERENCES sys_user(id),
    completed_revision_id bigint,
    review_id bigint REFERENCES kb_answer_card_review(id),
    upper_cut bigint,
    UNIQUE (id,base_revision_id),
    FOREIGN KEY (base_revision_id,card_id) REFERENCES kb_answer_card_revision(id,card_id),
    FOREIGN KEY (completed_revision_id,card_id) REFERENCES kb_answer_card_revision(id,card_id),
    CHECK (num_nonnulls(completed_at,completed_by,completed_revision_id,review_id,upper_cut) IN (0,5))
);
COMMENT ON TABLE kb_answer_card_impact_task IS '标准答案卡变更复核待办，进度由动作和当前资格决定';
COMMENT ON COLUMN kb_answer_card_impact_task.id IS '固定复核待办标识';
COMMENT ON COLUMN kb_answer_card_impact_task.card_id IS '所属卡片标识';
COMMENT ON COLUMN kb_answer_card_impact_task.base_revision_id IS '首次受影响的发布修订标识';
COMMENT ON COLUMN kb_answer_card_impact_task.created_at IS '实际建单时间，带时区';
COMMENT ON COLUMN kb_answer_card_impact_task.tenure IS '本次责任任职代次，存量初始为0';
COMMENT ON COLUMN kb_answer_card_impact_task.signal IS '最新来源或换人时已覆盖的提交位置，0表示尚无日常来源事件';
COMMENT ON COLUMN kb_answer_card_impact_task.blocker IS 'NEEDS_REASSIGN需改派、ARCHIVED空间归档、NO_SOURCE无可用依据，空为可继续';
COMMENT ON COLUMN kb_answer_card_impact_task.block_epoch IS '连续受阻状态变化序号';
COMMENT ON COLUMN kb_answer_card_impact_task.checked_at IS '最近资格检查时间，带时区';
COMMENT ON COLUMN kb_answer_card_impact_task.reassign_cursor IS '当前需改派代次已枚举管理者用户标识游标';
COMMENT ON COLUMN kb_answer_card_impact_task.reassign_complete IS '当前需改派代次的管理者枚举是否结束';
COMMENT ON COLUMN kb_answer_card_impact_task.completed_at IS '结案批准时间，带时区，空为活动';
COMMENT ON COLUMN kb_answer_card_impact_task.completed_by IS '结案时责任人标识，独立于审核人';
COMMENT ON COLUMN kb_answer_card_impact_task.completed_revision_id IS '解决全部影响的新发布修订标识';
COMMENT ON COLUMN kb_answer_card_impact_task.review_id IS '结案的实际批准轮次标识';
COMMENT ON COLUMN kb_answer_card_impact_task.upper_cut IS '原修订覆盖的最大事件位置，含上界';
CREATE UNIQUE INDEX impact_active ON kb_answer_card_impact_task(card_id) WHERE completed_at IS NULL;
CREATE INDEX impact_check ON kb_answer_card_impact_task(checked_at NULLS FIRST,id) WHERE completed_at IS NULL;
CREATE INDEX impact_completed ON kb_answer_card_impact_task(completed_by,id DESC);

-- 防止覆盖结案或使用其他卡片、未批准的轮次结案。
CREATE FUNCTION kb_guard_impact_task() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP='DELETE' OR (TG_OP='UPDATE' AND (OLD.completed_at IS NOT NULL OR
        (OLD.id,OLD.card_id,OLD.base_revision_id,OLD.created_at) IS DISTINCT FROM
        (NEW.id,NEW.card_id,NEW.base_revision_id,NEW.created_at))) THEN
        RAISE EXCEPTION 'immutable impact task';
    END IF;
    IF TG_OP='INSERT' AND (NEW.completed_at IS NOT NULL OR NOT EXISTS (
        SELECT 1 FROM kb_answer_card c WHERE c.id=NEW.card_id AND c.published_revision_id=NEW.base_revision_id)) THEN
        RAISE EXCEPTION 'impact task requires current publication';
    END IF;
    IF NEW.completed_at IS NOT NULL AND NOT EXISTS (
        SELECT 1 FROM kb_answer_card_review r JOIN kb_answer_card_impact_action a ON a.review_id=r.id
        WHERE r.id=NEW.review_id AND r.card_id=NEW.card_id AND r.revision_id=NEW.completed_revision_id
          AND r.state='APPROVED' AND r.decided_at=NEW.completed_at AND a.kind='APPROVED'
          AND a.base_revision_id=NEW.base_revision_id AND a.revision_id=r.revision_id
          AND a.source_cut=NEW.upper_cut AND a.responsible_id=NEW.completed_by) THEN
        RAISE EXCEPTION 'missing impact approval';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER impact_task_guard BEFORE INSERT OR UPDATE OR DELETE ON kb_answer_card_impact_task
    FOR EACH ROW EXECUTE FUNCTION kb_guard_impact_task();

-- 按卡片原绑定逐次记录；初始化和结案时每份依据分别只有一行，结案快照不计变更次数。
CREATE TABLE kb_answer_card_impact_change (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    task_id bigint NOT NULL,
    base_revision_id bigint NOT NULL,
    document_id bigint NOT NULL,
    target_version_id bigint NOT NULL,
    applicability bigint NOT NULL,
    kind text NOT NULL CHECK (kind IN ('INITIALIZATION','PUBLICATION','APPLICABILITY','CLOSURE')),
    event_position bigint REFERENCES kb_answer_card_impact_event(position),
    occurred_at timestamptz NOT NULL,
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY (task_id,base_revision_id) REFERENCES kb_answer_card_impact_task(id,base_revision_id),
    FOREIGN KEY (base_revision_id,document_id) REFERENCES kb_answer_card_source(revision_id,document_id),
    FOREIGN KEY (target_version_id,document_id) REFERENCES kb_document_version(id,doc_id),
    UNIQUE (task_id,event_position),
    CHECK ((event_position IS NULL)=(kind IN ('INITIALIZATION','CLOSURE')))
);
COMMENT ON TABLE kb_answer_card_impact_change IS '待办来源变化明细与结案时固定对照';
COMMENT ON COLUMN kb_answer_card_impact_change.id IS '待办内变化记录标识';
COMMENT ON COLUMN kb_answer_card_impact_change.task_id IS '所属复核待办标识';
COMMENT ON COLUMN kb_answer_card_impact_change.base_revision_id IS '原卡片修订标识，与来源文档共同定位绑定';
COMMENT ON COLUMN kb_answer_card_impact_change.document_id IS '原绑定文档标识';
COMMENT ON COLUMN kb_answer_card_impact_change.target_version_id IS '对应时点的核对版本标识';
COMMENT ON COLUMN kb_answer_card_impact_change.applicability IS '核对版本的适用期修订号';
COMMENT ON COLUMN kb_answer_card_impact_change.kind IS 'INITIALIZATION补建、PUBLICATION换版、APPLICABILITY日期更正、CLOSURE结案对照';
COMMENT ON COLUMN kb_answer_card_impact_change.event_position IS '关联日常事件位置，快照为空';
COMMENT ON COLUMN kb_answer_card_impact_change.occurred_at IS '原事件时间或实际核对时间，带时区';
COMMENT ON COLUMN kb_answer_card_impact_change.recorded_at IS '明细实际写入时间，带时区';
CREATE UNIQUE INDEX impact_snapshot ON kb_answer_card_impact_change(task_id,document_id,kind) WHERE event_position IS NULL;
CREATE INDEX impact_reverse ON kb_answer_card_impact_change(document_id,target_version_id,task_id);
CREATE FUNCTION kb_guard_impact_change() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    source_event kb_answer_card_impact_event%ROWTYPE;
BEGIN
    IF TG_OP<>'INSERT' THEN RAISE EXCEPTION 'immutable impact change'; END IF;
    IF NEW.event_position IS NOT NULL THEN
        SELECT * INTO STRICT source_event FROM kb_answer_card_impact_event WHERE position=NEW.event_position;
        IF source_event.document_id<>NEW.document_id OR source_event.version_id<>NEW.target_version_id
            OR source_event.applicability<>NEW.applicability
            OR NEW.kind<>(CASE WHEN source_event.publication_id IS NULL THEN 'APPLICABILITY' ELSE 'PUBLICATION' END)
            OR NEW.occurred_at<>source_event.occurred_at THEN
            RAISE EXCEPTION 'impact change event mismatch';
        END IF;
        -- 迟到事件只能归入原修订自己的发布区间，且必须改变该份固定依据。
        IF NOT EXISTS (
            SELECT 1 FROM kb_answer_card_impact_task t
            JOIN kb_answer_card_source s ON s.revision_id=t.base_revision_id AND s.document_id=NEW.document_id
            LEFT JOIN kb_answer_card_impact_action a ON a.kind='APPROVED' AND a.revision_id=t.base_revision_id
            CROSS JOIN kb_answer_card_impact_bootstrap b
            WHERE t.id=NEW.task_id AND NEW.event_position>COALESCE(a.source_cut,b.cut)
                AND (t.upper_cut IS NULL OR NEW.event_position<=t.upper_cut)
                AND ((NEW.kind='PUBLICATION' AND NEW.target_version_id<>s.version_id)
                    OR (NEW.kind='APPLICABILITY' AND NEW.target_version_id=s.version_id
                        AND NEW.applicability>s.applicability_version))) THEN
            RAISE EXCEPTION 'impact event outside publication interval';
        END IF;
    ELSIF NEW.kind='CLOSURE' AND NOT EXISTS (
        SELECT 1 FROM kb_answer_card_impact_task t
        JOIN kb_answer_card_source s ON s.revision_id=t.base_revision_id AND s.document_id=NEW.document_id
        JOIN kb_document d ON d.id=s.document_id
        LEFT JOIN kb_document_version_applicability dates ON dates.version_id=COALESCE(d.current_version_id,s.version_id)
        WHERE t.id=NEW.task_id AND t.completed_at IS NULL
            AND NEW.target_version_id=COALESCE(d.current_version_id,s.version_id)
            AND NEW.applicability=COALESCE(dates.applicability_version,0)) THEN
        RAISE EXCEPTION 'impact closure target mismatch';
    ELSIF NEW.kind='INITIALIZATION' AND NOT EXISTS (
        SELECT 1 FROM kb_answer_card_impact_task t WHERE t.id=NEW.task_id AND t.completed_at IS NULL) THEN
        RAISE EXCEPTION 'initialization requires active task';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER impact_change_guard BEFORE INSERT ON kb_answer_card_impact_change
    FOR EACH ROW EXECUTE FUNCTION kb_guard_impact_change();
CREATE TRIGGER impact_change_fixed BEFORE UPDATE OR DELETE ON kb_answer_card_impact_change
    FOR EACH ROW EXECUTE FUNCTION reject_answer_card_fact_mutation();

-- 结案和原依据对照在同一事务内成组生效；对照写入早于待办更新，故延至提交核对。
CREATE FUNCTION kb_verify_impact_closure() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    task_key bigint;
BEGIN
    IF TG_TABLE_NAME='kb_answer_card_impact_task' THEN
        task_key := NEW.id;
    ELSE
        task_key := NEW.task_id;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM kb_answer_card_impact_task t
        WHERE t.id=task_key AND t.completed_at IS NOT NULL AND NOT EXISTS (
            SELECT 1 FROM kb_answer_card_source s WHERE s.revision_id=t.base_revision_id AND NOT EXISTS (
                SELECT 1 FROM kb_answer_card_impact_change ch WHERE ch.task_id=t.id AND ch.kind='CLOSURE'
                    AND ch.document_id=s.document_id AND ch.occurred_at=t.completed_at))) THEN
        RAISE EXCEPTION 'incomplete impact closure';
    END IF;
    RETURN NEW;
END $$;
CREATE CONSTRAINT TRIGGER impact_closure_task AFTER UPDATE ON kb_answer_card_impact_task
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (NEW.completed_at IS NOT NULL)
    EXECUTE FUNCTION kb_verify_impact_closure();
CREATE CONSTRAINT TRIGGER impact_closure_target AFTER INSERT ON kb_answer_card_impact_change
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (NEW.kind='CLOSURE')
    EXECUTE FUNCTION kb_verify_impact_closure();

-- 待办时间线仅保存固定类别、来源身份和修订轮次，不复制正文、审核意见或权限快照。
CREATE TABLE kb_answer_card_impact_history (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    task_id bigint NOT NULL REFERENCES kb_answer_card_impact_task(id),
    kind text NOT NULL CHECK (kind IN ('CREATED','MERGED','DRAFT','IN_REVIEW','APPROVED','REJECTED','WITHDRAWN',
        'ASSIGNED','BLOCKED','RECOVERED')),
    action_id bigint REFERENCES kb_answer_card_impact_action(id),
    change_id bigint REFERENCES kb_answer_card_impact_change(id),
    epoch bigint NOT NULL DEFAULT 0 CHECK (epoch>=0),
    blocker text CHECK (blocker IN ('NEEDS_REASSIGN','ARCHIVED','NO_SOURCE')),
    revision_id bigint REFERENCES kb_answer_card_revision(id),
    review_id bigint REFERENCES kb_answer_card_review(id),
    occurred_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    CHECK (
        (kind='CREATED' AND action_id IS NULL AND change_id IS NULL AND epoch=0 AND blocker IS NULL
            AND revision_id IS NULL AND review_id IS NULL) OR
        (kind='MERGED' AND action_id IS NULL AND change_id IS NOT NULL AND epoch=0 AND blocker IS NULL
            AND revision_id IS NULL AND review_id IS NULL) OR
        (kind IN ('DRAFT','IN_REVIEW','APPROVED','REJECTED','WITHDRAWN','ASSIGNED')
            AND action_id IS NOT NULL AND change_id IS NULL AND epoch=0 AND blocker IS NULL) OR
        (kind='BLOCKED' AND action_id IS NULL AND change_id IS NULL AND epoch>0 AND blocker IS NOT NULL
            AND revision_id IS NULL AND review_id IS NULL) OR
        (kind='RECOVERED' AND action_id IS NULL AND change_id IS NULL AND epoch>0 AND blocker IS NULL
            AND revision_id IS NULL AND review_id IS NULL))
);
COMMENT ON TABLE kb_answer_card_impact_history IS '答案卡影响待办的追加式创建、合并、动作及阻碍时间线';
COMMENT ON COLUMN kb_answer_card_impact_history.id IS '待办处理历史记录标识，按登记顺序分页';
COMMENT ON COLUMN kb_answer_card_impact_history.task_id IS '关联复核待办标识';
COMMENT ON COLUMN kb_answer_card_impact_history.kind IS 'CREATED建单、MERGED合并、固定卡片动作、BLOCKED受阻、RECOVERED恢复';
COMMENT ON COLUMN kb_answer_card_impact_history.action_id IS '对应卡片动作标识，动作记录非空';
COMMENT ON COLUMN kb_answer_card_impact_history.change_id IS '对应来源变化标识，合并记录非空';
COMMENT ON COLUMN kb_answer_card_impact_history.epoch IS '受阻状态变化序号，非阻碍记录为0';
COMMENT ON COLUMN kb_answer_card_impact_history.blocker IS 'NEEDS_REASSIGN需改派、ARCHIVED已归档、NO_SOURCE无依据；恢复时为空';
COMMENT ON COLUMN kb_answer_card_impact_history.revision_id IS '对应答案内容修订标识，无修订动作时为空';
COMMENT ON COLUMN kb_answer_card_impact_history.review_id IS '对应审核轮次标识，无审核动作时为空';
COMMENT ON COLUMN kb_answer_card_impact_history.occurred_at IS '业务动作或阻碍实际发生时间，带时区';
COMMENT ON COLUMN kb_answer_card_impact_history.recorded_at IS '时间线记录写入时间，带时区';
CREATE UNIQUE INDEX impact_history_created ON kb_answer_card_impact_history(task_id) WHERE kind='CREATED';
CREATE UNIQUE INDEX impact_history_change ON kb_answer_card_impact_history(task_id,change_id) WHERE kind='MERGED';
CREATE UNIQUE INDEX impact_history_action ON kb_answer_card_impact_history(task_id,action_id)
    WHERE kind IN ('DRAFT','IN_REVIEW','APPROVED','REJECTED','WITHDRAWN','ASSIGNED');
CREATE UNIQUE INDEX impact_history_block_epoch ON kb_answer_card_impact_history(task_id,epoch,kind)
    WHERE kind IN ('BLOCKED','RECOVERED');
CREATE FUNCTION kb_guard_impact_history() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    task kb_answer_card_impact_task%ROWTYPE;
    action kb_answer_card_impact_action%ROWTYPE;
    change kb_answer_card_impact_change%ROWTYPE;
BEGIN
    IF TG_OP<>'INSERT' THEN RAISE EXCEPTION 'immutable impact history'; END IF;
    SELECT * INTO STRICT task FROM kb_answer_card_impact_task WHERE id=NEW.task_id;
    IF NEW.action_id IS NOT NULL THEN
        SELECT * INTO STRICT action FROM kb_answer_card_impact_action WHERE id=NEW.action_id;
        IF action.card_id<>task.card_id OR action.base_revision_id IS DISTINCT FROM task.base_revision_id
            OR action.kind<>NEW.kind OR action.revision_id IS DISTINCT FROM NEW.revision_id
            OR action.review_id IS DISTINCT FROM NEW.review_id THEN
            RAISE EXCEPTION 'impact history action mismatch';
        END IF;
    END IF;
    IF NEW.change_id IS NOT NULL THEN
        SELECT * INTO STRICT change FROM kb_answer_card_impact_change WHERE id=NEW.change_id;
        IF NEW.kind<>'MERGED' OR change.task_id<>task.id THEN
            RAISE EXCEPTION 'impact history change mismatch';
        END IF;
    END IF;
    IF NEW.kind IN ('BLOCKED','RECOVERED') AND NEW.epoch<>task.block_epoch THEN
        RAISE EXCEPTION 'impact history epoch mismatch';
    END IF;
    IF NEW.kind='BLOCKED' AND NEW.blocker IS DISTINCT FROM task.blocker THEN
        RAISE EXCEPTION 'impact history blocker mismatch';
    END IF;
    IF NEW.kind='RECOVERED' AND task.blocker IS NOT NULL THEN
        RAISE EXCEPTION 'impact history recovery mismatch';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER impact_history_guard BEFORE INSERT OR UPDATE OR DELETE ON kb_answer_card_impact_history
    FOR EACH ROW EXECUTE FUNCTION kb_guard_impact_history();
CREATE TRIGGER impact_history_fixed BEFORE UPDATE OR DELETE ON kb_answer_card_impact_history
    FOR EACH ROW EXECUTE FUNCTION reject_answer_card_fact_mutation();

-- 日常按任职与轮次、改派按受阻代次、汇总按唯一批次分别去重。
CREATE TABLE kb_answer_card_impact_delivery (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    recipient bigint NOT NULL REFERENCES sys_user(id),
    kind text NOT NULL CHECK (kind IN ('REVIEW','REASSIGN','SUMMARY')),
    task_id bigint REFERENCES kb_answer_card_impact_task(id),
    epoch bigint NOT NULL,
    signal bigint NOT NULL,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    notified boolean NOT NULL DEFAULT false,
    status text NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','SENT','SUPPRESSED')),
    lease_owner text,
    claim_token bigint NOT NULL DEFAULT 0,
    lease_until timestamptz,
    next_attempt_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    attempts int NOT NULL DEFAULT 0,
    takeovers int NOT NULL DEFAULT 0,
    error_class text CHECK (error_class IS NULL OR error_class IN ('DERIVATION_FAILED')),
    UNIQUE (id,recipient),
    CHECK ((kind='SUMMARY')=(task_id IS NULL)),
    CHECK (kind='REVIEW' OR signal=0),
    CHECK ((status='SENT')=notified),
    CHECK ((lease_owner IS NULL)=(lease_until IS NULL))
);
COMMENT ON TABLE kb_answer_card_impact_delivery IS '按当前职责派生的站内提醒工作';
COMMENT ON COLUMN kb_answer_card_impact_delivery.id IS '受控提醒来源UUID';
COMMENT ON COLUMN kb_answer_card_impact_delivery.recipient IS '目标收件人用户标识';
COMMENT ON COLUMN kb_answer_card_impact_delivery.kind IS 'REVIEW复核、REASSIGN需改派、SUMMARY初始化汇总';
COMMENT ON COLUMN kb_answer_card_impact_delivery.task_id IS '关联待办标识，仅汇总为空';
COMMENT ON COLUMN kb_answer_card_impact_delivery.epoch IS '任职代次、受阻序号或单一初始化批次1';
COMMENT ON COLUMN kb_answer_card_impact_delivery.signal IS '本轮已覆盖的来源位置，改派及汇总为0';
COMMENT ON COLUMN kb_answer_card_impact_delivery.created_at IS '工作登记时间，带时区';
COMMENT ON COLUMN kb_answer_card_impact_delivery.notified IS '是否已与站内通知一并提交，false待发送，true已生成';
COMMENT ON COLUMN kb_answer_card_impact_delivery.status IS 'PENDING待派生、SENT已生成通知、SUPPRESSED资格已确认失效';
COMMENT ON COLUMN kb_answer_card_impact_delivery.lease_owner IS '当前派生实例标识，空为未领取';
COMMENT ON COLUMN kb_answer_card_impact_delivery.claim_token IS '每次派生领取递增的租约代次';
COMMENT ON COLUMN kb_answer_card_impact_delivery.lease_until IS '当前派生租约截止时间，带时区';
COMMENT ON COLUMN kb_answer_card_impact_delivery.next_attempt_at IS '下次领取时间，带时区';
COMMENT ON COLUMN kb_answer_card_impact_delivery.attempts IS '连续派生失败次数';
COMMENT ON COLUMN kb_answer_card_impact_delivery.takeovers IS '过期且仍有领取者的派生租约被接管次数';
COMMENT ON COLUMN kb_answer_card_impact_delivery.error_class IS '固定失败类别DERIVATION_FAILED，不包含原始异常';
CREATE UNIQUE INDEX impact_signal_unique ON kb_answer_card_impact_delivery(task_id,epoch,recipient,kind,signal);
CREATE UNIQUE INDEX impact_summary_unique ON kb_answer_card_impact_delivery(recipient) WHERE kind='SUMMARY';
CREATE INDEX impact_delivery_due ON kb_answer_card_impact_delivery(created_at) WHERE NOT notified;
CREATE INDEX impact_delivery_claim ON kb_answer_card_impact_delivery(next_attempt_at,created_at,id)
    WHERE status='PENDING';

-- 汇总保留原成员，避免新待办或重新任职维持过时的汇总。
CREATE TABLE kb_answer_card_impact_delivery_member (
    delivery_id uuid NOT NULL REFERENCES kb_answer_card_impact_delivery(id),
    task_id bigint PRIMARY KEY REFERENCES kb_answer_card_impact_task(id),
    tenure bigint NOT NULL
);
COMMENT ON TABLE kb_answer_card_impact_delivery_member IS '汇总时固定的待办和任职关系';
COMMENT ON COLUMN kb_answer_card_impact_delivery_member.delivery_id IS '关联初始化汇总工作UUID';
COMMENT ON COLUMN kb_answer_card_impact_delivery_member.task_id IS '汇总当时的存量待办标识';
COMMENT ON COLUMN kb_answer_card_impact_delivery_member.tenure IS '汇总当时的责任人任职代次';
CREATE INDEX impact_summary_members ON kb_answer_card_impact_delivery_member(delivery_id);
CREATE TRIGGER impact_members_fixed BEFORE UPDATE OR DELETE ON kb_answer_card_impact_delivery_member
    FOR EACH ROW EXECUTE FUNCTION reject_answer_card_fact_mutation();

-- 仅扩充收件箱的来源集合，保留前三类的唯一约束及外键。
ALTER TABLE kb_user_notification ADD COLUMN impact_delivery_id uuid,
    ADD COLUMN impact_read_cut bigint,
    ADD CONSTRAINT ck_impact_read_cut CHECK (((type='ANSWER_CARD_IMPACT_REVIEW' AND read_at IS NOT NULL)
        = (impact_read_cut IS NOT NULL)) AND (impact_read_cut IS NULL OR impact_read_cut>=0)),
    DROP CONSTRAINT ck_user_notification_source, DROP CONSTRAINT ck_user_notification_type_source,
    ADD CONSTRAINT ck_user_notification_source CHECK (num_nonnulls(event_id,gap_event_id,knowledge_delivery_id,impact_delivery_id)=1),
    ADD CONSTRAINT ck_user_notification_type_source CHECK (
        (event_id IS NOT NULL AND type IN ('REVIEW_SUBMITTED','REVIEW_APPROVED','REVIEW_REJECTED','COMMENT_REPLIED')) OR
        (gap_event_id IS NOT NULL AND type IN ('GAP_CREATED','GAP_RETURNED','GAP_ASSIGNED','GAP_SOLUTION_SUBMITTED',
            'GAP_SOLUTION_REJECTED','GAP_RESOLVED','GAP_WITHDRAWN','GAP_CLOSED')) OR
        (knowledge_delivery_id IS NOT NULL AND type IN ('SUBSCRIBED_VERSION_PUBLISHED','KNOWLEDGE_WEEKLY_DIGEST')) OR
        (impact_delivery_id IS NOT NULL AND type IN ('ANSWER_CARD_IMPACT_REVIEW','ANSWER_CARD_IMPACT_REASSIGN','ANSWER_CARD_IMPACT_SUMMARY'))),
    ADD UNIQUE (impact_delivery_id,recipient_user_id),
    ADD FOREIGN KEY (impact_delivery_id,recipient_user_id) REFERENCES kb_answer_card_impact_delivery(id,recipient);
COMMENT ON COLUMN kb_user_notification.impact_delivery_id IS '答案卡影响提醒工作UUID，其他来源为空';
COMMENT ON COLUMN kb_user_notification.impact_read_cut IS '日常复核提醒首次已读时已提交的最大知识位置，未读及其他类型为空';

-- 先校验调用方未改写身份或旧已读事实，再在首次已读的通知行锁内只读提交位置。
-- 即使同一待办的早期事件迟至已读后才完成分析，也只补记明细，不创建新的未读轮次。
CREATE OR REPLACE FUNCTION protect_user_notification() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP='DELETE' OR (to_jsonb(NEW)-'read_at') IS DISTINCT FROM (to_jsonb(OLD)-'read_at')
        OR (OLD.read_at IS NOT NULL AND OLD.read_at IS DISTINCT FROM NEW.read_at) THEN
        RAISE EXCEPTION 'notification identity and first read are immutable';
    END IF;
    IF OLD.type='ANSWER_CARD_IMPACT_REVIEW' AND OLD.read_at IS NULL AND NEW.read_at IS NOT NULL THEN
        SELECT position INTO STRICT NEW.impact_read_cut FROM kb_knowledge_order WHERE singleton AND protocol_version=1;
    END IF;
    RETURN NEW;
END $$;

-- 同一次提交内验证工作终态、收件人和通知类型；其他来源沿用原约束。
CREATE FUNCTION kb_verify_impact_delivery() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    key_id uuid;
    job kb_answer_card_impact_delivery%ROWTYPE;
BEGIN
    IF TG_TABLE_NAME='kb_user_notification' THEN
        key_id := NEW.impact_delivery_id;
    ELSE
        key_id := NEW.id;
    END IF;
    IF key_id IS NULL THEN RETURN NEW; END IF;
    SELECT * INTO STRICT job FROM kb_answer_card_impact_delivery WHERE id=key_id;
    IF job.notified IS DISTINCT FROM EXISTS (SELECT 1 FROM kb_user_notification WHERE impact_delivery_id=key_id)
        OR EXISTS (SELECT 1 FROM kb_user_notification WHERE impact_delivery_id=key_id AND type<>('ANSWER_CARD_IMPACT_'||job.kind)) THEN
        RAISE EXCEPTION 'impact delivery mismatch';
    END IF;
    RETURN NEW;
END $$;
CREATE CONSTRAINT TRIGGER impact_delivery_pair AFTER INSERT OR UPDATE ON kb_answer_card_impact_delivery
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION kb_verify_impact_delivery();
CREATE CONSTRAINT TRIGGER impact_inbox_pair AFTER INSERT ON kb_user_notification
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION kb_verify_impact_delivery();
