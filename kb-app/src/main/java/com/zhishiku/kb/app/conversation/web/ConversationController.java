package com.zhishiku.kb.app.conversation.web;

import cn.dev33.satoken.stp.StpUtil;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.zhishiku.kb.app.conversation.model.ConversationPage;
import com.zhishiku.kb.app.conversation.model.ConversationView;
import com.zhishiku.kb.app.conversation.model.CreationResult;
import com.zhishiku.kb.app.conversation.model.TurnPage;
import com.zhishiku.kb.app.conversation.model.TurnView;
import com.zhishiku.kb.app.conversation.service.ConversationService;
import com.zhishiku.kb.app.conversation.service.TurnExecutionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * 个人私有会话；所有敏感响应禁止缓存。
 */
@RestController
@Tag(name = "本人私有会话", description = "普通问答与专题共用私有历史、状态核对和删除入口")
@ApiResponse(responseCode = "400", description = "输入、游标或请求标识无效")
@ApiResponse(responseCode = "401", description = "当前会话未认证或已失效")
@ApiResponse(responseCode = "403", description = "身份停用或必须修改密码")
@ApiResponse(responseCode = "404", description = "他人、已删或不存在的会话或轮次，不披露具体原因")
@ApiResponse(responseCode = "503", description = "持久化或权限核对暂不可用")
@RequestMapping("/api/conversations")
@ConditionalOnProperty(prefix = "kb.conversation", name = "enabled", havingValue = "true")
public class ConversationController {
    private final ConversationService conversations;
    private final TurnExecutionService execution;

    public ConversationController(ConversationService conversations, TurnExecutionService execution) {
        this.conversations = conversations;
        this.execution = execution;
    }

    @Getter
    @Setter
    @Schema(description = "创建本人会话")
    @JsonDeserialize(using = CreateRequestDeserializer.class)
    public static class CreateRequest {
        @Schema(description = "可选标题，缺省为新会话")
        private String title;
        @Schema(description = "1–128 字符的幂等请求标识")
        private String requestId;

        @JsonAnySetter
        public void unknown(String key, Object value) {
            throw ConversationService.invalid();
        }
    }

    @PostMapping
    @Operation(summary = "创建本人普通会话", description = "创建CHAT，专题须使用专用创建端点")
    @ApiResponse(responseCode = "201", description = "首次创建普通会话", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "200", description = "原创建意图匹配重放", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "409", description = "原请求标识绑定了不同标题或专题意图")
    public ResponseEntity<CreationResult> create(
            @RequestBody
            CreateRequest request,
            @Parameter(name = "X-Request-Id", description = "去空白后1至128码点的幂等标识；正文未传时必需，同时出现须一致")
            @RequestHeader(value = "X-Request-Id", required = false)
            String header
    ) {
        var result = conversations.create(StpUtil.getLoginIdAsLong(), request.getTitle(), request.getRequestId(),
                header);
        return ResponseEntity.status(result.replayed() ? 200 : 201).cacheControl(CacheControl.noStore()).body(result);
    }

    @GetMapping
    @Operation(summary = "按创建顺序分页本人会话")
    @ApiResponse(responseCode = "200", description = "本人会话元数据页，kind明确为CHAT或TOPIC，无范围名称", useReturnTypeSchema = true)
    public ResponseEntity<ConversationPage> list(
            @Parameter(name = "limit", description = "每页条数，1至100，默认20")
            @RequestParam(required = false)
            Integer limit,
            @Parameter(name = "cursor", description = "上一页返回的创建顺序游标，首次省略")
            @RequestParam(required = false)
            String cursor
    ) {
        return response(conversations.list(StpUtil.getLoginIdAsLong(), limit, cursor));
    }

    @GetMapping("/{id}")
    @Operation(summary = "读取本人会话元数据")
    @ApiResponse(responseCode = "200", description = "本人标题、用途、轮次序号与活动状态，不含执行资格", useReturnTypeSchema = true)
    public ResponseEntity<ConversationView> detail(
            @Parameter(name = "id", required = true, description = "本人会话正整数ID，专题与会话共用ID")
            @PathVariable
            long id
    ) {
        return response(conversations.detail(StpUtil.getLoginIdAsLong(), id));
    }

    @GetMapping("/{id}/turns")
    @Operation(summary = "按当前权限读取本人历史")
    @ApiResponse(responseCode = "200", description = "按轮次序号升序分页，完整来源不可读时整条回答屏蔽", useReturnTypeSchema = true)
    public ResponseEntity<TurnPage> turns(
            @Parameter(name = "id", required = true, description = "本人会话正整数ID")
            @PathVariable
            long id,
            @Parameter(name = "limit", description = "每页条数，1至100，默认20")
            @RequestParam(required = false)
            Integer limit,
            @Parameter(name = "cursor", description = "上一页末轮次序号，非负整数；首次省略")
            @RequestParam(required = false)
            Long cursor
    ) {
        return response(conversations.turns(StpUtil.getLoginIdAsLong(), id, limit, cursor));
    }

    @GetMapping("/{id}/turns/{turn}")
    @Operation(summary = "按当前权限读取本人单轮")
    @ApiResponse(responseCode = "200", description = "当前获准的原固定版本历史和费用状态", useReturnTypeSchema = true)
    public ResponseEntity<TurnView> turn(
            @Parameter(name = "id", required = true, description = "本人会话正整数ID")
            @PathVariable
            long id,
            @Parameter(name = "turn", required = true, description = "所属原轮次UUID")
            @PathVariable
            UUID turn
    ) {
        return response(conversations.turn(StpUtil.getLoginIdAsLong(), id, turn));
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "删除正文并保留最小账本墓碑")
    @ApiResponse(responseCode = "204", description = "首次或重复删除成功，无响应体；专题范围同事务清理，保留原用途墓碑")
    public ResponseEntity<Void> delete(
            @Parameter(name = "id", required = true, description = "本人会话或专题正整数ID")
            @PathVariable
            long id
    ) {
        execution.delete(StpUtil.getLoginIdAsLong(), id);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    private static <T> ResponseEntity<T> response(T value) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);
    }
}

