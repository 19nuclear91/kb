package com.zhishiku.kb.app.space.mapper;

import com.zhishiku.kb.app.space.model.SpaceAclRecord;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.time.Instant;
import java.time.OffsetDateTime;

/**
 * 文档级例外授权的持久化。
 *
 * <p>独立于 {@link SpaceMapper}：例外授权是"空间为主、文档为例外"里的例外一侧，
 * 生命周期跟着文档走（{@code kb_document_acl.doc_id} 对文档级联），
 * 而空间 ACL 跟着空间走。放在一起会让删除空间时的级联语义变得难以推理。
 */
@Mapper
public interface DocumentAclMapper {

    @Select("SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(#{key}, 0))")
    int lockRequest(@Param("key") String key);

    /**
     * 文档当前所属空间。例外授权的判定依据就是这个空间，不是请求里声称的任何一个。
     */
    @Select("""
            SELECT d.space_id FROM kb_document d
             WHERE d.id = #{documentId} AND d.status <> 'deleted'
            """)
    Long findOwningSpaceId(@Param("documentId") long documentId);

    @Select("""
            SELECT d.space_id FROM kb_document d
             WHERE d.id = #{documentId} AND d.status <> 'deleted'
             FOR UPDATE
            """)
    Long lockOwningSpaceId(@Param("documentId") long documentId);

    @Select("""
            SELECT count(*) FROM kb_document_acl
             WHERE doc_id = #{documentId}
               AND principal_type = #{principalType}
               AND principal_id = #{principalId}
               AND permission = #{permission}
            """)
    long countAcl(@Param("documentId") long documentId,
                  @Param("principalType") short principalType,
                  @Param("principalId") long principalId,
                  @Param("permission") String permission);

    @Insert("""
            INSERT INTO kb_document_acl (doc_id, principal_type, principal_id, permission,
                expires_at, review_due_at, revision)
            SELECT #{documentId}, #{principalType}, #{principalId}, #{permission},
                #{expiresAt,jdbcType=TIMESTAMP_WITH_TIMEZONE},
                LEAST(statement_timestamp() + (#{reviewCycleDays} * INTERVAL '1 day'),
                    COALESCE(#{expiresAt,jdbcType=TIMESTAMP_WITH_TIMEZONE}, 'infinity'::timestamptz)), 1
            WHERE (#{expiresAt,jdbcType=TIMESTAMP_WITH_TIMEZONE} IS NULL
                   OR #{expiresAt,jdbcType=TIMESTAMP_WITH_TIMEZONE} > statement_timestamp())
              AND EXISTS (SELECT 1 FROM kb_document d WHERE d.id = #{documentId} AND d.status <> 'deleted')
            ON CONFLICT (doc_id, principal_type, principal_id, permission) DO UPDATE
               SET expires_at = EXCLUDED.expires_at,
                   review_due_at = EXCLUDED.review_due_at,
                   last_reviewed_at = NULL,
                   revision = kb_document_acl.revision + 1
             WHERE kb_document_acl.expires_at IS NOT NULL
               AND kb_document_acl.expires_at <= statement_timestamp()
               AND (EXCLUDED.expires_at IS NULL OR EXCLUDED.expires_at > statement_timestamp())
            """)
    int grantAclVersioned(@Param("documentId") long documentId,
                          @Param("principalType") short principalType,
                          @Param("principalId") long principalId,
                          @Param("permission") String permission,
                          @Param("expiresAt") OffsetDateTime expiresAt,
                          @Param("reviewCycleDays") int reviewCycleDays);

    @Insert("""
            INSERT INTO kb_document_acl (doc_id, principal_type, principal_id, permission)
            VALUES (#{documentId}, #{principalType}, #{principalId}, #{permission})
            ON CONFLICT (doc_id, principal_type, principal_id, permission) DO NOTHING
            """)
    int grantAcl(@Param("documentId") long documentId,
                 @Param("principalType") short principalType,
                 @Param("principalId") long principalId,
                 @Param("permission") String permission);

    @Delete("""
            DELETE FROM kb_document_acl
             WHERE doc_id = #{documentId}
               AND principal_type = #{principalType}
               AND principal_id = #{principalId}
               AND permission = #{permission}
            """)
    int revokeAcl(@Param("documentId") long documentId,
                  @Param("principalType") short principalType,
                  @Param("principalId") long principalId,
                  @Param("permission") String permission);

    @Select("SELECT statement_timestamp()")
    Instant databaseTime();

    @Select("""
            SELECT a.id, d.space_id, a.principal_type, a.principal_id, a.permission, a.principal_key,
                   CASE a.principal_type
                     WHEN 1 THEN (SELECT u.display_name FROM sys_user u WHERE u.id = a.principal_id)
                     WHEN 2 THEN (SELECT r.name FROM sys_role r WHERE r.id = a.principal_id)
                     WHEN 3 THEN (SELECT d2.name FROM sys_dept d2 WHERE d2.id = a.principal_id)
                   END AS principal_name,
                   a.expires_at, a.review_due_at, a.last_reviewed_at, a.revision,
                   (a.expires_at IS NULL OR a.expires_at > statement_timestamp()) AS active,
                   CASE
                     WHEN a.review_due_at <= statement_timestamp() THEN 'REVIEW_DUE'
                     WHEN a.review_due_at <= statement_timestamp() + (#{upcomingWindowDays} * INTERVAL '1 day')
                       OR (a.expires_at IS NOT NULL AND a.expires_at <= statement_timestamp() + (#{upcomingWindowDays} * INTERVAL '1 day'))
                         THEN 'UPCOMING_REVIEW'
                     WHEN a.last_reviewed_at IS NOT NULL THEN 'CONFIRMED'
                     ELSE 'PENDING'
                   END AS review_status
              FROM kb_document_acl a JOIN kb_document d ON d.id = a.doc_id
             WHERE a.doc_id = #{documentId} AND d.status <> 'deleted'
             ORDER BY a.principal_type, a.principal_id, a.permission
            """)
    List<SpaceAclRecord> listAcl(@Param("documentId") long documentId,
                                 @Param("upcomingWindowDays") int upcomingWindowDays);

    @Select("""
            SELECT a.id, d.space_id, a.principal_type, a.principal_id, a.permission, a.principal_key,
                   CASE a.principal_type
                     WHEN 1 THEN (SELECT u.display_name FROM sys_user u WHERE u.id = a.principal_id)
                     WHEN 2 THEN (SELECT r.name FROM sys_role r WHERE r.id = a.principal_id)
                     WHEN 3 THEN (SELECT d2.name FROM sys_dept d2 WHERE d2.id = a.principal_id)
                   END AS principal_name,
                   a.expires_at, a.review_due_at, a.last_reviewed_at, a.revision,
                   (a.expires_at IS NULL OR a.expires_at > statement_timestamp()) AS active,
                   CASE
                     WHEN a.review_due_at <= statement_timestamp() THEN 'REVIEW_DUE'
                     WHEN a.review_due_at <= statement_timestamp() + (#{upcomingWindowDays} * INTERVAL '1 day')
                       OR (a.expires_at IS NOT NULL AND a.expires_at <= statement_timestamp() + (#{upcomingWindowDays} * INTERVAL '1 day'))
                         THEN 'UPCOMING_REVIEW'
                     WHEN a.last_reviewed_at IS NOT NULL THEN 'CONFIRMED'
                     ELSE 'PENDING'
                   END AS review_status
              FROM kb_document_acl a JOIN kb_document d ON d.id = a.doc_id
             WHERE a.doc_id = #{documentId} AND d.status <> 'deleted'
               AND a.principal_type = #{principalType} AND a.principal_id = #{principalId}
               AND a.permission = #{permission}
            """)
    SpaceAclRecord findAcl(@Param("documentId") long documentId,
                           @Param("principalType") short principalType,
                           @Param("principalId") long principalId,
                           @Param("permission") String permission,
                           @Param("upcomingWindowDays") int upcomingWindowDays);

    @Select("""
            SELECT a.id, d.space_id, a.principal_type, a.principal_id, a.permission, a.principal_key,
                   CASE a.principal_type
                     WHEN 1 THEN (SELECT u.display_name FROM sys_user u WHERE u.id = a.principal_id)
                     WHEN 2 THEN (SELECT r.name FROM sys_role r WHERE r.id = a.principal_id)
                     WHEN 3 THEN (SELECT d2.name FROM sys_dept d2 WHERE d2.id = a.principal_id)
                   END AS principal_name,
                   a.expires_at, a.review_due_at, a.last_reviewed_at, a.revision,
                   (a.expires_at IS NULL OR a.expires_at > statement_timestamp()) AS active,
                   CASE
                     WHEN a.review_due_at <= statement_timestamp() THEN 'REVIEW_DUE'
                     WHEN a.review_due_at <= statement_timestamp() + (#{upcomingWindowDays} * INTERVAL '1 day')
                       OR (a.expires_at IS NOT NULL AND a.expires_at <= statement_timestamp()
                           + (#{upcomingWindowDays} * INTERVAL '1 day')) THEN 'UPCOMING_REVIEW'
                     WHEN a.last_reviewed_at IS NOT NULL THEN 'CONFIRMED'
                     ELSE 'PENDING'
                   END AS review_status
              FROM kb_document_acl a
              JOIN kb_document d ON d.id = a.doc_id
             WHERE a.doc_id = #{documentId} AND d.status <> 'deleted'
               AND a.principal_type = #{principalType} AND a.principal_id = #{principalId}
               AND a.permission = #{permission}
             FOR UPDATE OF a, d
            """)
    SpaceAclRecord lockAcl(
            @Param("documentId")
            long documentId,
            @Param("principalType")
            short principalType,
            @Param("principalId")
            long principalId,
            @Param("permission")
            String permission,
            @Param("upcomingWindowDays")
            int upcomingWindowDays
    );

    @Update("""
            UPDATE kb_document_acl
               SET expires_at = #{expiresAt,jdbcType=TIMESTAMP_WITH_TIMEZONE},
                   review_due_at = LEAST(review_due_at,
                       COALESCE(#{expiresAt,jdbcType=TIMESTAMP_WITH_TIMEZONE}, 'infinity'::timestamptz)),
                   revision = revision + 1
             WHERE doc_id = #{documentId} AND principal_type = #{principalType}
               AND principal_id = #{principalId} AND permission = #{permission}
               AND revision = #{expectedRevision}
               AND (expires_at IS NULL OR expires_at > statement_timestamp())
               AND (#{expiresAt,jdbcType=TIMESTAMP_WITH_TIMEZONE} IS NULL
                    OR #{expiresAt,jdbcType=TIMESTAMP_WITH_TIMEZONE} > statement_timestamp())
               AND EXISTS (SELECT 1 FROM kb_document d
                            WHERE d.id = kb_document_acl.doc_id AND d.status <> 'deleted')
            """)
    int changeAclDeadline(@Param("documentId") long documentId,
                          @Param("principalType") short principalType,
                          @Param("principalId") long principalId,
                          @Param("permission") String permission,
                          @Param("expectedRevision") long expectedRevision,
                          @Param("expiresAt") OffsetDateTime expiresAt);

    @Insert("""
            INSERT INTO sys_authorization_review_event
                (source_kind, source_grant_id, source_revision, actor_user_id, operation_scope, request_id,
                 action, occurred_at, before_expires_at, after_expires_at, before_review_due_at, after_review_due_at)
            VALUES ('DOCUMENT_ACL', #{grantId}, #{revision}, #{actorUserId}, #{operationScope}, #{requestId},
                    #{action}, statement_timestamp(), #{beforeExpiresAt,jdbcType=TIMESTAMP_WITH_TIMEZONE},
                    #{afterExpiresAt,jdbcType=TIMESTAMP_WITH_TIMEZONE},
                    #{beforeReviewDueAt,jdbcType=TIMESTAMP_WITH_TIMEZONE},
                    #{afterReviewDueAt,jdbcType=TIMESTAMP_WITH_TIMEZONE})
            """)
    int appendAuthorizationReviewEvent(@Param("grantId") long grantId,
                                       @Param("revision") long revision,
                                       @Param("actorUserId") long actorUserId,
                                       @Param("operationScope") String operationScope,
                                       @Param("requestId") String requestId,
                                       @Param("action") String action,
                                       @Param("beforeExpiresAt") OffsetDateTime beforeExpiresAt,
                                       @Param("afterExpiresAt") OffsetDateTime afterExpiresAt,
                                       @Param("beforeReviewDueAt") OffsetDateTime beforeReviewDueAt,
                                       @Param("afterReviewDueAt") OffsetDateTime afterReviewDueAt);

    @Select("""
            SELECT COALESCE(clearance_level, 0) FROM sys_user WHERE id = #{userId} AND enabled = true
            """)
    Short findUserClearance(@Param("userId") long userId);

    @Select("""
            SELECT count(*) FROM kb_document
             WHERE id = #{documentId} AND security_level > #{clearance}
            """)
    long countDocumentAboveClearance(@Param("documentId") long documentId,
                                     @Param("clearance") short clearance);

    /**
     * 展开部门或角色的有效成员用户 ID，仅用于回执统计密级。
     *
     * <p>口径与空间 ACL 一致：部门按物化路径向下生效，角色取其全部启用成员。
     */
    List<Long> listAclUserIds(@Param("principalType") short principalType,
                              @Param("principalId") long principalId);
}
