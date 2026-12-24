package com.nivilization.server.game;

import com.nivilization.server.common.error.ApiException;
import com.nivilization.server.common.error.ErrorCode;
import com.nivilization.server.common.redis.RedisKeys;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

@Service
public class CountryListService {


    private final StringRedisTemplate redis;

    public CountryListService(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public CountryListResponse findAll(String gameId) {

        if (gameId == null || !gameId.matches("[A-Za-z0-9-]+")) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }

        if (!Boolean.TRUE.equals(redis.hasKey(RedisKeys.state(gameId)))) {
            throw new ApiException(ErrorCode.GAME_NOT_FOUND);
        }

        Map<String, String> statuses =
                redis.<String, String>opsForHash()
                        .entries(RedisKeys.countries(gameId));

        List<CountryListResponse.Country> result = new ArrayList<>();

        for (CountryDefinitions.CountryDefinition country : CountryDefinitions.all()) {
            String status = statuses.get(country.countryId());

            if (status == null) {
                continue;
            }

            Long count = redis.opsForSet().size(
                    RedisKeys.cells(gameId, country.countryId())
            );

            result.add(new CountryListResponse.Country(
                    country.countryId(),
                    country.name(),
                    "ALIVE".equals(status),
                    count == null ? 0 : count
            ));
        }

        return new CountryListResponse(result);
    }

}
