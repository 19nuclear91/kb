package com.zhishiku.kb.app.notification.model;

import java.util.UUID;

/** 答案卡复核通知的当前工作授权事实，不包含卡片正文或来源标题。 */
public record ImpactNotificationFact(
        /** 固定提醒来源工作 UUID。 */
        UUID deliveryId,
        /** 提醒工作种类：REVIEW、REASSIGN 或 SUMMARY。 */
        String kind,
        /** 固定待办标识；汇总提醒为空。 */
        Long taskId,
        /** 卡片所属空间标识；汇总提醒为空。 */
        Long spaceId,
        /** 工作所属用户标识。 */
        Long recipientUserId,
        /** 提醒登记时的工作代次。 */
        Long epoch,
        /** 提醒覆盖的来源位置。 */
        Long signal,
        /** 通知工作是否已提交。 */
        boolean notified,
        /** 当前收件人仍具备该工作的访问或改派资格。 */
        boolean visible
) {
}
