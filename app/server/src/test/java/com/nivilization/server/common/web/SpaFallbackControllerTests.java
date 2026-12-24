package com.nivilization.server.common.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 화면 주소를 직접 열거나 새로고침하면 첫 페이지로 보낸다. API 주소는 건드리지 않는다. */
class SpaFallbackControllerTests {

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new SpaFallbackController()).build();

    @Test
    void 화면_주소는_첫_페이지로_보낸다() throws Exception {
        for (String path : new String[] {"/country", "/game", "/result", "/replay", "/replay/elimination", "/replay/file"}) {
            mvc.perform(get(path)).andExpect(forwardedUrl("/index.html"));
        }
    }

    @Test
    void API_주소는_건드리지_않는다() throws Exception {
        mvc.perform(get("/api/v1/games/1/snapshot")).andExpect(status().isNotFound());
    }
}
