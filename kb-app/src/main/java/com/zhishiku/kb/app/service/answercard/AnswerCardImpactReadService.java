package com.zhishiku.kb.app.service.answercard;

import com.zhishiku.kb.app.domain.dto.answercard.AnswerCardImpactPageInput;
import com.zhishiku.kb.app.domain.vo.answercard.AnswerCardImpactViews;

public interface AnswerCardImpactReadService {
    AnswerCardImpactViews.Page<AnswerCardImpactViews.Item> mine(long actor, AnswerCardImpactPageInput input);
    AnswerCardImpactViews.DocumentPage documents(long actor, long documentId, long versionId, AnswerCardImpactPageInput input);
    AnswerCardImpactViews.Task task(long actor, long taskId);
    AnswerCardImpactViews.Page<AnswerCardImpactViews.Change> changes(long actor, long taskId, AnswerCardImpactPageInput input);
    AnswerCardImpactViews.Page<AnswerCardImpactViews.History> history(long actor, long taskId, AnswerCardImpactPageInput input);
    AnswerCardImpactViews.Initialization initialization(long actor);
}
