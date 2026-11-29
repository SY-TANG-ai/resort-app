package com.resort.adapter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * dev：写日志不发信，避免消耗 DirectMail 的 2000 封终身配额。
 * 同时把发出的邮件留在内存里，测试可以断言「发了几封、发给谁、正文里有什么」
 * （TC-MEM 的临时密码、TC-JOB 的提醒去重都靠它）。
 * Stage 4 换成 AliyunDirectMailSender 后本类保留给 dev profile 用。
 */
@Service
public class StubMailSender implements MailSender {

    private static final Logger log = LoggerFactory.getLogger(StubMailSender.class);

    /** 一封已发送的邮件（dev 用，不落库）。 */
    public record Sent(String to, String subject, String body) {
    }

    private final List<Sent> sent = Collections.synchronizedList(new ArrayList<Sent>());

    @Override
    public boolean send(String to, String subject, String body) {
        sent.add(new Sent(to, subject, body));
        log.info("[MAIL-STUB] to={} subject={} body={}", to, subject, body);
        return true;
    }

    /** 已经"发"出去的全部邮件，按发送顺序。 */
    public List<Sent> sent() {
        synchronized (sent) {
            return new ArrayList<Sent>(sent);
        }
    }

    /** 最近一封，没有则返回 null。 */
    public Sent last() {
        synchronized (sent) {
            return sent.isEmpty() ? null : sent.get(sent.size() - 1);
        }
    }

    public void clear() {
        sent.clear();
    }
}
