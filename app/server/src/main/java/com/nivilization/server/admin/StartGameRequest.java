package com.nivilization.server.admin;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * 새 판 시작 요청 (API-ADM-001). 시간 단위는 초, 칸은 "x-y"(0부터).
 * 모든 항목이 선택이다. 보내지 않은 항목은 저장된 기본 설정(settings:default), 그것도 없으면 코드 기본값을 쓴다.
 * 요청 > 저장된 기본 설정 > 코드 기본값 순서다 (GameSettingsResolver).
 */
public record StartGameRequest(
        @Min(1) Integer width,
        @Min(1) Integer height,
        @DecimalMin(value = "0.0", inclusive = false) @DecimalMax("1.0") Double threshold,
        @Min(1) Integer initialTime,
        @Min(1) Integer maxTime,
        @Size(min = 2) List<@Valid @NotNull CountryStart> countries) {

    public static final StartGameRequest EMPTY = new StartGameRequest(null, null, null, null, null, null);

    public record CountryStart(
            @NotBlank @Pattern(regexp = "\\d+") String countryId,
            @NotNull @Size(min = 1) List<@Pattern(regexp = "\\d+-\\d+") String> startCells) {
    }
}
