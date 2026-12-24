package com.nivilization.server.common.web;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * 화면 주소로 직접 들어오거나 새로고침해도 화면이 열리게 한다.
 * 화면(React)이 서버의 static 폴더에 들어 있을 때 쓴다. 화면의 라우트(App.tsx)와 같은 목록이다.
 * API(/api)와 상태 확인(/actuator)은 건드리지 않아서 없는 API는 그대로 404가 난다.
 */
@Controller
public class SpaFallbackController {

    @GetMapping({"/country", "/game", "/result", "/replay", "/replay/elimination", "/replay/file"})
    public String index() {
        return "forward:/index.html";
    }
}
