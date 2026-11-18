package com.resort.adapter;

import org.springframework.stereotype.Service;

/** dev：写日志不发信，避免消耗 DirectMail 的 2000 封终身配额。 */
@Service
public class StubMailSender implements MailSender {

    @Override
    public boolean send(String to, String subject, String body) {
        // TODO(P1): 接 DirectMail；重试循环必须加硬上限（2000 封终身、限 200/天）
        return true;
    }
}
