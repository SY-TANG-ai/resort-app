package com.resort.adapter;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 提醒 / 房态通知模板：英文、关键信息齐全、没有残留中文。 */
class MailTemplatesTest {

    private static final LocalDate D = LocalDate.of(2026, 12, 22);

    @Test
    @DisplayName("FR-04 提醒：标题有前缀和订单号，正文有房型、间数、入住和退房日期")
    void reminder() {
        MailTemplates.Mail mail = MailTemplates.reminder("Vito", "R20261213001", "Deluxe", D, D.plusDays(1), 2);
        assertEquals("[Check-in reminder] Your booking R20261213001 checks in tomorrow", mail.subject());
        assertTrue(mail.body().startsWith("Dear Vito,"));
        assertTrue(mail.body().contains("Deluxe x 2 rooms"));
        assertTrue(mail.body().contains("Check-in: 2026-12-22"));
        assertTrue(mail.body().contains("Check-out: 2026-12-23"));
        assertTrue(MailTemplates.reminder("Vito", "R1", "Suite", D, D.plusDays(1), 1).body().contains("x 1 room\n"));
        assertNoChinese(mail);
    }

    @Test
    @DisplayName("FR-07 房态通知：标题有订单号和日期，正文有房号；没有姓名时称呼 Guest")
    void roomChange() {
        MailTemplates.Mail mail = MailTemplates.roomChange("", "R20261213001", "D-201", D);
        assertEquals("[Room change notice] Room for booking R20261213001 is unavailable on 2026-12-22", mail.subject());
        assertTrue(mail.body().startsWith("Dear Guest,"));
        assertTrue(mail.body().contains("room D-201"));
        assertNoChinese(mail);
    }

    private static void assertNoChinese(MailTemplates.Mail mail) {
        assertFalse((mail.subject() + mail.body()).codePoints().anyMatch(c -> c >= 0x4E00 && c <= 0x9FFF),
                "邮件里不应有中文：" + mail.subject());
    }
}
