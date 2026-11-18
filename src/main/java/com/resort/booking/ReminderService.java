package com.resort.booking;

import com.resort.web.StubFixtures;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * 入住前 1 天提醒（DS v3.0）：每日 scheduled job 调 sendDailyReminders(today)，
 * 选「次日入住且还没有 reminder 记录」的有效订单，每单发一封，发信统一走 MailSender。
 * POST /api/reminders/run 只是演示按钮，不写进正式流程。
 */
@Service
public class ReminderService {

    public Object sendDailyReminders(Map<String, Object> request) {
        // TODO(P1): 每日 job + 按 Reminder 记录去重 + 重试硬上限
        return StubFixtures.payload("C-17");
    }
}
