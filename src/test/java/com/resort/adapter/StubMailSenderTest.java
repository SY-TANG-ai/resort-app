package com.resort.adapter;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** dev / test 的 StubMailSender：结果按固定规则给出，日志不泄露邮箱和正文。 */
@ExtendWith(OutputCaptureExtension.class)
class StubMailSenderTest {

    private static StubMailSender sender(String... profiles) {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles(profiles);
        return new StubMailSender(env);
    }

    @Test
    @DisplayName("正常地址 → true；空地址、没有 @、fail 开头 → false；每封都进发件箱")
    void deterministicResults() {
        StubMailSender mail = sender("test");

        assertTrue(mail.send("rose@example.com", "s", "b"));
        assertFalse(mail.send("fail-reminder@example.com", "s", "b"));
        assertFalse(mail.send("not-an-address", "s", "b"));
        assertFalse(mail.send(null, "s", "b"));

        assertEquals(4, mail.outbox().size());
        assertTrue(mail.outbox().get(0).accepted());
        assertFalse(mail.outbox().get(1).accepted());
    }

    @Test
    @DisplayName("DS-EXT-07：test / cloud 日志只有打码邮箱、标题和正文长度，没有正文")
    void logsDoNotContainBodyOutsideDev(CapturedOutput output) {
        sender("test").send("rose@example.com", "会员密码重置", "临时密码：Ab3dE7gH");

        assertTrue(output.getOut().contains("r***@example.com"));
        assertFalse(output.getOut().contains("rose@example.com"), "完整邮箱不能进日志");
        assertFalse(output.getOut().contains("Ab3dE7gH"), "正文（临时密码）不能进日志");
    }

    @Test
    @DisplayName("只有 dev profile 才把正文写进日志（本机演示要看到临时密码）")
    void devLogsBody(CapturedOutput output) {
        sender("dev").send("rose@example.com", "会员密码重置", "临时密码：Ab3dE7gH");
        assertTrue(output.getOut().contains("Ab3dE7gH"));
    }

    @Test
    @DisplayName("mask：只留首字母和域名")
    void mask() {
        assertEquals("r***@example.com", StubMailSender.mask("rose@example.com"));
        assertEquals("(empty)", StubMailSender.mask(""));
        assertEquals("***", StubMailSender.mask("@example.com"));
    }
}
