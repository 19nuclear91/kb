package com.zhishiku.kb.app.controller.answercard;

import com.zhishiku.kb.app.domain.dto.answercard.AnswerCardImpactPageInput;
import com.zhishiku.kb.app.query.QueryParameters;
import com.zhishiku.kb.app.service.answercard.AnswerCardFailure;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;

/** 答案卡影响接口专用的无正文、无重复参数解码器。 */
public final class AnswerCardImpactInput {
    private AnswerCardImpactInput() {
    }

    public static AnswerCardImpactPageInput page(HttpServletRequest request, boolean mine) {
        return page(request, mine, true);
    }

    public static AnswerCardImpactPageInput page(HttpServletRequest request, boolean mine, boolean statusAllowed) {
        var input = new LinkedHashMap<String, List<String>>();
        request.getParameterMap().forEach((key, values) -> input.put(key, Arrays.asList(values)));
        QueryParameters parameters;
        if (mine) {
            parameters = new QueryParameters(input, "spaceId", "status", "limit", "cursor");
        } else if (statusAllowed) {
            parameters = new QueryParameters(input, "status", "limit", "cursor");
        } else {
            parameters = new QueryParameters(input, "limit", "cursor");
        }
        try {
            if (request.getInputStream().read() != -1) {
                throw AnswerCardFailure.invalid();
            }
        } catch (IOException failure) {
            throw AnswerCardFailure.invalid();
        }
        String status = statusAllowed ? parameters.exactText("status", 16) : null;
        return new AnswerCardImpactPageInput(mine ? parameters.positive("spaceId") : null, status,
                parameters.limit(), parameters.cursor());
    }
}
