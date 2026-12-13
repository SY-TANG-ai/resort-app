package com.resort.adapter;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 真实 DirectMail 发信（测试阶段 4 第 3 条，@Tag("external")）。
 * 只有设置了下面 4 个环境变量才会运行，平时 mvn test 自动跳过，不消耗配额：
 *   DIRECTMAIL_ACCESS_KEY_ID、DIRECTMAIL_ACCESS_SECRET、DIRECTMAIL_FROM、DIRECTMAIL_TEST_TO（团队测试邮箱）
 * 运行：mvn test -Dtest=DirectMailExternalTest
 * 通过后到测试邮箱截图，存 test-report/evidence/member-3/。
 */
@Tag("external")
@EnabledIfEnvironmentVariable(named = "DIRECTMAIL_ACCESS_KEY_ID", matches = ".+")
@EnabledIfEnvironmentVariable(named = "DIRECTMAIL_TEST_TO", matches = ".+@.+")
class DirectMailExternalTest {

    @Test
    @DisplayName("DS-EXT-04：真实发送一封入住提醒到团队测试邮箱")
    void sendsRealReminder() {
        DirectMailSender mail = new DirectMailSender("https://dm.aliyuncs.com/",
                System.getenv("DIRECTMAIL_ACCESS_KEY_ID"), System.getenv("DIRECTMAIL_ACCESS_SECRET"),
                System.getenv("DIRECTMAIL_FROM"), "Holiday Resort", 3000, 5000, 1, 5, 5, 0,
                Clock.system(ZoneId.of("Asia/Shanghai")));
        MailTemplates.Mail reminder = MailTemplates.reminder("Test Guest", "R-EXTERNAL-TEST", "Deluxe",
                LocalDate.now().plusDays(1), LocalDate.now().plusDays(2), 1);

        assertTrue(mail.send(System.getenv("DIRECTMAIL_TEST_TO"), reminder.subject(), reminder.body()));
    }

    @Test
    @DisplayName("DS-EXT-04 / FR-07：真实发送一封房态变更通知到团队测试邮箱")
    void sendsRealRoomChangeNotice() {
        DirectMailSender mail = new DirectMailSender("https://dm.aliyuncs.com/",
                System.getenv("DIRECTMAIL_ACCESS_KEY_ID"), System.getenv("DIRECTMAIL_ACCESS_SECRET"),
                System.getenv("DIRECTMAIL_FROM"), "Holiday Resort", 3000, 5000, 1, 5, 5, 0,
                Clock.system(ZoneId.of("Asia/Shanghai")));
        MailTemplates.Mail notice = MailTemplates.roomChange("Test Guest", "R-EXTERNAL-TEST", "D-201",
                LocalDate.now().plusDays(1));

        assertTrue(mail.send(System.getenv("DIRECTMAIL_TEST_TO"), notice.subject(), notice.body()));
    }
}
