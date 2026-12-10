package com.resort.system;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * TC-DS-UI-A11Y 的自动检查部分（DS-UI-05 ~ 08）：页面能访问，并且包含 label、读屏播报区、帮助入口、
 * 焦点样式、44px 和读屏专用文字等结构。键盘走查、200% 缩放、视觉焦点仍需人工检查并截图（见 M3 证据表）。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class StaticPagesAccessibilityTest {

    @Autowired
    private TestRestTemplate rest;

    private String page(String path) {
        String body = rest.getForObject(path, String.class);
        assertNotNull(body, path + " 必须可以访问");
        return body;
    }

    @Test
    @DisplayName("DS-UI-07：admin.html 每个输入框都有对应的 <label for>，有 lang、帮助入口和读屏播报区")
    void adminPageHasLabelsHelpAndLiveRegion() {
        String html = page("/admin");

        assertTrue(html.contains("<html lang=\"en\">"));
        assertTrue(html.contains("href=\"/styles.css"));
        assertTrue(html.contains("href=\"/admin/help"), "必须有帮助入口");
        assertTrue(html.contains("aria-live=\"polite\""), "操作结果要能被读屏软件朗读");
        assertFalse(html.contains("href=\"/guest"));
        assertFalse(page("/guest").contains("href=\"/admin"));
        assertTrue(html.contains("role=\"alertdialog\""), "冲突确认框要有角色");

        Matcher inputs = Pattern.compile("<(input|select)[^>]*\\bid=\"([^\"]+)\"").matcher(html);
        int count = 0;
        while (inputs.find()) {
            count++;
            String id = inputs.group(2);
            assertTrue(html.contains("<label for=\"" + id + "\""), "输入框 #" + id + " 缺少 <label for>");
        }
        assertEquals(19, count, "admin.html 的输入框数量变了，请确认新输入框也有 label");
    }

    @Test
    @DisplayName("DS-UI-06/08：styles.css 有可见焦点、44px 最小尺寸、读屏专用文字和横向滚动表格")
    void stylesheetHasAccessibilityRules() {
        String css = page("/styles.css");

        assertTrue(css.contains(":focus-visible"));
        assertTrue(css.contains("min-height: 44px"));
        assertTrue(css.contains("min-width: 44px"));
        assertTrue(css.contains(".sr-only"));
        assertTrue(css.contains("overflow-x: auto"), "200% 缩放时宽表格要能横向滚动");
        assertTrue(css.contains("prefers-reduced-motion"));
    }

    @Test
    @DisplayName("DS-UI-08：help.html 覆盖客人、会员、管理员和键盘 / 放大说明")
    void helpPageCoversAllTasks() {
        String html = page("/guest/help");

        for (String anchor : new String[]{"id=\"search\"", "id=\"pay\"", "id=\"order\"", "id=\"member\"",
                "id=\"access\""}) {
            assertTrue(html.contains(anchor), "帮助页缺少 " + anchor);
        }
        assertTrue(html.contains("15 minutes"));
        assertFalse(html.contains("id=\"staff\""));
        String staffHelp = page("/admin/help");
        assertTrue(staffHelp.contains("id=\"staff\""));
        assertTrue(staffHelp.contains("id=\"access\""));
        assertFalse(staffHelp.contains("id=\"member\""));
        assertFalse(staffHelp.contains("href=\"/guest"));
        assertTrue(html.contains("<kbd>Tab</kbd>"));
    }

    @Test
    @DisplayName("DS-UI-05：admin.js 的状态都有可读文字，不只靠颜色")
    void adminScriptUsesTextStatuses() {
        String js = page("/admin.js");

        for (String text : new String[]{"Reserved", "Checked in", "Checked out", "Cancelled", "Available", "Blocked", "Closed"}) {
            assertTrue(js.contains(text), "admin.js 缺少状态文字：" + text);
        }
        assertTrue(js.contains("No changes were saved"), "失败提示要说明操作是否生效");
    }
}
