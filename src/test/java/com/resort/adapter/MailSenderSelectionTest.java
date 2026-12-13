package com.resort.adapter;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 锁死发信实现的选择规则（Owner：成员 3）：只看 resort.mail.mode，不看 profile。
 * 这样 demo 服务器加环境变量 RESORT_MAIL_MODE=directmail 就能真实发信，不必切到 cloud profile。
 */
class MailSenderSelectionTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withBean(Clock.class, () -> Clock.system(ZoneId.of("Asia/Shanghai")))
            .withUserConfiguration(StubMailSender.class, DirectMailSender.class);

    @Test
    @DisplayName("没配 resort.mail.mode → StubMailSender（本地开发、测试的默认行为不变）")
    void defaultsToStub() {
        runner.run(ctx -> {
            assertThat(ctx).hasSingleBean(MailSender.class);
            assertThat(ctx.getBean(MailSender.class)).isInstanceOf(StubMailSender.class);
        });
    }

    @Test
    @DisplayName("mode=log → StubMailSender，即使 profile 是 demo")
    void logModeUsesStub() {
        runner.withPropertyValues("resort.mail.mode=log", "spring.profiles.active=demo").run(ctx ->
                assertThat(ctx.getBean(MailSender.class)).isInstanceOf(StubMailSender.class));
    }

    @Test
    @DisplayName("mode=directmail → DirectMailSender，与 profile 无关（demo 也行）")
    void directmailModeUsesDirectMail() {
        runner.withPropertyValues("resort.mail.mode=directmail", "spring.profiles.active=demo").run(ctx -> {
            assertThat(ctx).hasSingleBean(MailSender.class);
            assertThat(ctx.getBean(MailSender.class)).isInstanceOf(DirectMailSender.class);
        });
    }

    @Test
    @DisplayName("mode 写错 → 一个发信实现都没有，依赖 MailSender 的服务会让启动失败，而不是悄悄不发信")
    void unknownModeHasNoSender() {
        runner.withPropertyValues("resort.mail.mode=smtp").run(ctx ->
                assertThat(ctx).doesNotHaveBean(MailSender.class));
    }
}
