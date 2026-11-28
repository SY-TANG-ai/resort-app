package com.resort.booking;

import com.resort.web.StubFixtures;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * 入住前 1 天提醒（DS v3.0）：每日 scheduled job 调 sendDailyReminders(today)，
 * 选「次日入住、状态 RESERVED、还没有 SENT 记录」的订单，每单发一封，发信统一走 MailSender。
 * 发信时才插入 reminder 记录（SENT 或 FAILED）；FAILED 的下次再试，同一订单最多试 3 次。
 * POST /api/reminders/run 只是演示按钮，不写进正式流程。
 */
@Service
public class ReminderService {

    public Object sendDailyReminders(Map<String, Object> request) {
        // TODO(P1): @Scheduled(cron = "0 0 9 * * *", zone = "Asia/Shanghai") 每天调用一次
        return StubFixtures.payload("C-17");
    }
}
