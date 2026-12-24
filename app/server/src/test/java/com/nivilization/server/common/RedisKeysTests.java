package com.nivilization.server.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nivilization.server.common.redis.RedisKeys;
import org.junit.jupiter.api.Test;

class RedisKeysTests {

    @Test
    void 게임_키는_해시_태그를_쓴다() {
        assertThat(RedisKeys.state("8f2c")).isEqualTo("game:{8f2c}:state");
        assertThat(RedisKeys.contest("8f2c", "12-7")).isEqualTo("game:{8f2c}:contest:12-7");
        assertThat(RedisKeys.cells("8f2c", "country-a")).isEqualTo("game:{8f2c}:cells:country-a");
        assertThat(RedisKeys.req("8f2c", "7c9e")).isEqualTo("game:{8f2c}:req:7c9e");
    }

    @Test
    void 전역_키는_games_접두어를_쓴다() {
        assertThat(RedisKeys.activeGames()).isEqualTo("games:active");
        assertThat(RedisKeys.deploymentLock()).isEqualTo("deployment:lock");
    }

    @Test
    void 사용자_식별_키는_전역_키다() {
        assertThat(RedisKeys.token("ab12")).isEqualTo("token:ab12");
        assertThat(RedisKeys.userSeq()).isEqualTo("users:seq");
    }

    @Test
    void 콜론과_중괄호가_든_ID는_거부한다() {
        assertThatThrownBy(() -> RedisKeys.state("a:b")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RedisKeys.state("a{b}")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RedisKeys.contest("8f2c", "")).isInstanceOf(IllegalArgumentException.class);
    }
}
