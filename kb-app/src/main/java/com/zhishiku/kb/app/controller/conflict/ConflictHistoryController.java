package com.zhishiku.kb.app.controller.conflict;

import cn.dev33.satoken.stp.StpUtil;
import com.zhishiku.kb.app.domain.req.conflict.ConflictRequests;
import com.zhishiku.kb.app.domain.vo.conflict.ConflictViews;
import com.zhishiku.kb.app.query.QueryParameters;
import com.zhishiku.kb.app.service.impl.conflict.ConflictHistoryService;
import com.zhishiku.kb.common.api.R;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 每次请求重新投影当前本人可读的固定来源历史。 */
@RestController
@RequiredArgsConstructor
@RequestMapping(path = ConflictAdmissionController.PATH, produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "个人冲突检查历史", description = "本人当前授权下的列表、固定版本证据和原复核历史")
public class ConflictHistoryController {
    private final ConflictHistoryService history;

    @GetMapping
    @Operation(summary = "分页读取本人可读检查", description = "主文档资格先过滤再分页，比较对汇总只统计当前可见参考。",
            parameters = {@Parameter(name = "cursor", description = "原查询返回的续页游标，首屏省略"),
                    @Parameter(name = "limit", description = "每页1至100条，默认20")})
    @ApiResponse(responseCode = "200", description = "当前可见检查分页", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "参数重复、无效或游标与身份不匹配")
    @ApiResponse(responseCode = "401", description = "当前身份无效")
    @ApiResponse(responseCode = "403", description = "当前身份已停用或必须修改密码")
    @ApiResponse(responseCode = "503", description = "当前权限或数据依赖无法确认")
    public ResponseEntity<R<ConflictViews.CheckPage>> list(
            @Parameter(hidden = true)
            @RequestParam
            MultiValueMap<String, String> input) {
        var query = new QueryParameters(input, "cursor", "limit");
        return ok(history.list(StpUtil.getTokenValue(), new ConflictRequests.PageQuery(query.cursor(), query.limit())));
    }

    @GetMapping("/{checkId}")
    @Operation(summary = "读取本人检查和可核验证据", description = "参考不可读时整对隐藏；原证据不能核验时不返回模型或本人复核正文。新版与日期更正只影响新鲜度，原日期保留。")
    @ApiResponse(responseCode = "200", description = "当前授权的完整详情；canReview表示当前本人复核资格", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "检查ID不是规范正十进制字符串")
    @ApiResponse(responseCode = "401", description = "当前身份无效")
    @ApiResponse(responseCode = "403", description = "当前身份已停用或必须修改密码")
    @ApiResponse(responseCode = "404", description = "非本人、主文档不可读、检查不存在或内容到期")
    @ApiResponse(responseCode = "503", description = "依赖读取失败，不能继续显示旧内容")
    public ResponseEntity<R<ConflictViews.CheckDetail>> detail(
            @Parameter(name = "checkId", required = true, description = "本人检查正整数ID，十进制字符串，最大为Java Long正数上限")
            @PathVariable
            String checkId) {
        return ok(history.detail(StpUtil.getTokenValue(), ConflictInput.id(checkId)));
    }

    private static <T> ResponseEntity<R<T>> ok(T value) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(R.ok(value));
    }
}
