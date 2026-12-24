package com.nivilization.server.replay;

import com.nivilization.server.common.error.ApiException;
import com.nivilization.server.common.error.ApiResponse;
import com.nivilization.server.common.error.ErrorCode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/games/{gameId}/replay")
public class ReplayController {

    private final ReplayService replayService;

    public ReplayController(ReplayService replayService) {
        this.replayService = replayService;
    }

    @GetMapping
    public ResponseEntity<ApiResponse.Success<ReplayResponse>> find(
            @PathVariable Long gameId,
            @RequestParam String scope,
            @RequestParam(required = false) Long countryId,
            @RequestParam(required = false) Long from,
            @RequestParam(required = false) Long to,
            @RequestParam(required = false) String cursor) {

        ReplayResponse response = replayService.find(
                gameId, scope, countryId, from, to, cursor
        );

        return ResponseEntity.ok(ApiResponse.ok(response));
    }

    /**
     * 기존 전체 기록 파일 API.
     * S3의 3종 리플레이 파일은 별도 형식이므로 이 경로에서는 제공하지 않는다.
     * 프론트엔드는 404를 받으면 브라우저에서 호환 형식 파일을 생성한다.
     */
    @GetMapping("/file")
    public void file(@PathVariable Long gameId) {
        if (gameId == null || gameId <= 0) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        throw new ApiException(ErrorCode.GAME_NOT_FOUND);
    }
}
