package com.zhishiku.kb.app.service.impl.answercard;

/** 领取代次或租约已变化；旧执行不得推进工作。 */
final class AnswerCardImpactLeaseLost extends RuntimeException {
    AnswerCardImpactLeaseLost() {
        super("答案卡影响分析租约已失效");
    }
}
