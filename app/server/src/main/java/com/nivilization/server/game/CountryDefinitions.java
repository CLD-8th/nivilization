package com.nivilization.server.game;

import java.util.List;

/**
 * 게임에서 공통으로 사용하는 국가 ID와 이름 정의.
 */
public final class CountryDefinitions {

    private static final List<CountryDefinition> COUNTRIES = List.of(
            new CountryDefinition("1", "위"),
            new CountryDefinition("2", "촉"),
            new CountryDefinition("3", "오"),
            new CountryDefinition("4", "한")
    );

    private CountryDefinitions() {
    }

    public static List<CountryDefinition> all() {
        return COUNTRIES;
    }

    public record CountryDefinition(
            String countryId,
            String name
    ) {
    }
}
