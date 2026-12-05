-- 用途：私有专题复用会话身份，保存不可变的有序选择；不保存来源名称或权限快照。
-- 存量与旧创建入口一律为 CHAT，不从历史正文推断专题。
ALTER TABLE kb_conversation ADD COLUMN kind varchar(8) NOT NULL DEFAULT 'CHAT'
    CHECK (kind IN ('CHAT', 'TOPIC'));
COMMENT ON COLUMN kb_conversation.kind IS '不可变会话用途：CHAT普通问答，TOPIC本人私有专题；删除后仍保留原用途';

-- 范围头与有序成员只关联会话；来源资源没有外键，删除来源不会缩减原选择。
CREATE TABLE kb_conversation_topic (
    conversation_id bigint PRIMARY KEY REFERENCES kb_conversation(id) ON DELETE CASCADE,
    scope_type varchar(16) NOT NULL CHECK (scope_type IN ('SPACES', 'DOCUMENTS')),
    member_count integer NOT NULL,
    scope_digest varchar(64) NOT NULL CHECK (scope_digest ~ '^[0-9a-f]{64}$'),
    CHECK (member_count BETWEEN 1 AND CASE WHEN scope_type = 'SPACES' THEN 5 ELSE 50 END)
);
COMMENT ON TABLE kb_conversation_topic IS '本人专题的不可变选择类型、数量与摘要；专题ID等于会话ID';
COMMENT ON COLUMN kb_conversation_topic.conversation_id IS '关联唯一私有会话ID，归属和删除状态由会话确定';
COMMENT ON COLUMN kb_conversation_topic.scope_type IS 'SPACES按所选空间当前成员检索；DOCUMENTS固定所选文档身份';
COMMENT ON COLUMN kb_conversation_topic.member_count IS '原选择成员数量；空间1至5个，文档1至50份，不随当前权限变化';
COMMENT ON COLUMN kb_conversation_topic.scope_digest IS 'TOPIC_SCOPE_V1有序范围编码的SHA-256小写十六进制摘要，不含名称、版本或权限';

CREATE TABLE kb_conversation_topic_member (
    conversation_id bigint NOT NULL REFERENCES kb_conversation_topic(conversation_id) ON DELETE CASCADE,
    ordinal integer NOT NULL CHECK (ordinal BETWEEN 0 AND 49),
    resource_id bigint NOT NULL CHECK (resource_id > 0),
    PRIMARY KEY (conversation_id, ordinal),
    UNIQUE (conversation_id, resource_id)
);
COMMENT ON TABLE kb_conversation_topic_member IS '专题原始有序选择，资源删除或撤权后仍保留身份直到本人删除专题';
COMMENT ON COLUMN kb_conversation_topic_member.conversation_id IS '关联专题头及其唯一会话ID';
COMMENT ON COLUMN kb_conversation_topic_member.ordinal IS '原选择位置，从0连续编号；不会按当前名称或资格重排';
COMMENT ON COLUMN kb_conversation_topic_member.resource_id IS '由范围类型决定的空间或文档正整数ID，不以资源外键级联删除';

-- 用途不可转换，已删除会话不可复活；保留既有最小幂等和结算墓碑。
CREATE FUNCTION kb_topic_conversation_immutable() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.kind IS DISTINCT FROM OLD.kind
       OR (OLD.deleted_at IS NOT NULL AND NEW.deleted_at IS DISTINCT FROM OLD.deleted_at) THEN
        RAISE EXCEPTION 'immutable conversation topic identity' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER kb_topic_conversation_immutable BEFORE UPDATE ON kb_conversation
    FOR EACH ROW EXECUTE FUNCTION kb_topic_conversation_immutable();

-- 活动会话不允许删范围再重建；删除必须先在同一事务写会话墓碑。
-- 父会话物理删除时允许外键级联清理，但没有对外物理删除入口。
CREATE FUNCTION kb_topic_scope_immutable() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    target_id bigint;
    parent_deleted timestamptz;
BEGIN
    IF TG_OP = 'UPDATE' THEN
        IF NEW IS DISTINCT FROM OLD THEN
            RAISE EXCEPTION 'immutable topic scope' USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;
    target_id := CASE WHEN TG_OP = 'DELETE' THEN OLD.conversation_id ELSE NEW.conversation_id END;
    SELECT deleted_at INTO parent_deleted FROM kb_conversation WHERE id = target_id FOR UPDATE;
    IF TG_OP = 'DELETE' THEN
        IF FOUND AND parent_deleted IS NULL THEN
            RAISE EXCEPTION 'active topic scope cannot be removed' USING ERRCODE = '23514';
        END IF;
        RETURN OLD;
    END IF;
    IF NOT FOUND OR parent_deleted IS NOT NULL THEN
        RAISE EXCEPTION 'deleted topic cannot acquire scope' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER kb_topic_header_immutable BEFORE INSERT OR UPDATE OR DELETE ON kb_conversation_topic
    FOR EACH ROW EXECUTE FUNCTION kb_topic_scope_immutable();
CREATE TRIGGER kb_topic_member_immutable BEFORE INSERT OR UPDATE OR DELETE ON kb_conversation_topic_member
    FOR EACH ROW EXECUTE FUNCTION kb_topic_scope_immutable();

-- 创建允许先会话后范围，删除允许先墓碑后清范围；仅在事务最终状态校验完整性。
-- 成员主键与唯一键避免重复，数量及连续序号共同防止遗漏或部分写入。
CREATE FUNCTION kb_topic_scope_complete() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    target_id bigint;
    parent_row kb_conversation%ROWTYPE;
    header_row kb_conversation_topic%ROWTYPE;
    header_found boolean;
    actual_count integer;
    first_ordinal integer;
    last_ordinal integer;
BEGIN
    IF TG_TABLE_NAME = 'kb_conversation' THEN
        target_id := CASE WHEN TG_OP = 'DELETE' THEN OLD.id ELSE NEW.id END;
    ELSE
        target_id := CASE WHEN TG_OP = 'DELETE' THEN OLD.conversation_id ELSE NEW.conversation_id END;
    END IF;
    SELECT * INTO parent_row FROM kb_conversation WHERE id = target_id;
    IF NOT FOUND THEN
        RETURN NULL;
    END IF;
    SELECT * INTO header_row FROM kb_conversation_topic WHERE conversation_id = target_id;
    header_found := FOUND;
    SELECT count(*), min(ordinal), max(ordinal) INTO actual_count, first_ordinal, last_ordinal
        FROM kb_conversation_topic_member WHERE conversation_id = target_id;
    IF parent_row.kind = 'TOPIC' AND parent_row.deleted_at IS NULL THEN
        IF NOT header_found OR actual_count <> header_row.member_count
           OR first_ordinal IS DISTINCT FROM 0 OR last_ordinal IS DISTINCT FROM (actual_count - 1) THEN
            RAISE EXCEPTION 'incomplete topic scope' USING ERRCODE = '23514';
        END IF;
    ELSIF header_found OR actual_count <> 0 THEN
        RAISE EXCEPTION 'chat or tombstone cannot retain topic scope' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END;
$$;
CREATE CONSTRAINT TRIGGER kb_topic_conversation_complete AFTER INSERT OR UPDATE OR DELETE ON kb_conversation
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION kb_topic_scope_complete();
CREATE CONSTRAINT TRIGGER kb_topic_header_complete AFTER INSERT OR UPDATE OR DELETE ON kb_conversation_topic
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION kb_topic_scope_complete();
CREATE CONSTRAINT TRIGGER kb_topic_member_complete AFTER INSERT OR UPDATE OR DELETE ON kb_conversation_topic_member
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION kb_topic_scope_complete();
