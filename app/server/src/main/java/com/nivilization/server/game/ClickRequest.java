package com.nivilization.server.game;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/** API-GAM-006 요청 본문. 화면이 스냅샷이나 변경분에서 본 그 칸의 타이머 세대다. */
public record ClickRequest(@NotNull @Min(0) Long timerGeneration) {
}
