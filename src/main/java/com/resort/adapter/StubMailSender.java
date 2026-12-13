package com.resort.adapter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 模拟发信实现（Owner：成员 3），resort.mail.mode = log 或没配置时启用（dev / test / demo 默认）：不连阿里云，把每封信写一行结构化日志，并留在内存发件箱里，
 * 避免消耗 DirectMail 的配额（2000 封总量、200 封/天）。
 *
 * 结果不是恒为 true，规则固定、可重复：
 *  - 收件地址为空或没有 @ → false（与真实服务商一致，地址无效发不出去）；
 *  - 收件人以 fail 开头（如 fail-reminder@example.com）→ false。测试和演示用它制造「发送失败」，
 *    验证 FAILED 记录和最多 3 次重试。
 *
 * 日志只写收件人（打码）、标题和正文长度。只有 dev profile 才把正文写进日志，
 * 方便本机演示时看到重置密码邮件里的临时密码；test 和 cloud 都不写正文。
 */
@Service
@ConditionalOnProperty(name = "resort.mail.mode", havingValue = "log", matchIfMissing = true)
public class StubMailSender implements MailSender {

    private static final Logger log = LoggerFactory.getLogger(StubMailSender.class);

    /** 发件箱最多保留的信件数，防止长时间运行时内存只增不减。 */
    private static final int OUTBOX_LIMIT = 200;

    /** 发件箱里的一封信。 */
    public record SentMail(String to, String subject, String body, boolean accepted) {
    }

    private final boolean logBody;
    private final List<SentMail> outbox = new ArrayList<>();

    public StubMailSender(Environment environment) {
        this.logBody = environment.acceptsProfiles(Profiles.of("dev", "demo"));
    }

    @Override
    public synchronized boolean send(String to, String subject, String body) {
        boolean accepted = isDeliverable(to);
        if (outbox.size() >= OUTBOX_LIMIT) {
            outbox.remove(0);
        }
        outbox.add(new SentMail(to, subject, body, accepted));
        int length = body == null ? 0 : body.length();
        if (logBody) {
            log.info("mail.stub result={} to={} subject=\"{}\" bodyLength={}\n{}",
                    accepted ? "SENT" : "FAILED", mask(to), subject, length, body);
        } else {
            log.info("mail.stub result={} to={} subject=\"{}\" bodyLength={}",
                    accepted ? "SENT" : "FAILED", mask(to), subject, length);
        }
        return accepted;
    }

    /** 发件箱快照（测试用：检查发给谁、发了几封、标题是什么）。 */
    public synchronized List<SentMail> outbox() {
        return new ArrayList<>(outbox);
    }

    public synchronized void clearOutbox() {
        outbox.clear();
    }

    private static boolean isDeliverable(String to) {
        if (to == null || to.isBlank() || !to.contains("@")) {
            return false;
        }
        return !to.trim().toLowerCase().startsWith("fail");
    }

    /** rose@example.com → r***@example.com：日志里不出现完整邮箱。 */
    static String mask(String email) {
        if (email == null || email.isBlank()) {
            return "(empty)";
        }
        int at = email.indexOf('@');
        if (at <= 0) {
            return "***";
        }
        return email.charAt(0) + "***" + email.substring(at);
    }
}
