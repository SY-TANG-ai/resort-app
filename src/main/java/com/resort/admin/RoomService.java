package com.resort.admin;

import com.resort.adapter.MailSender;
import com.resort.adapter.MailTemplates;
import com.resort.adapter.PmsInterface;
import com.resort.admin.RoomDtos.RoomDayView;
import com.resort.admin.RoomDtos.RoomOfferView;
import com.resort.admin.RoomDtos.UpdateRoomResult;
import com.resort.admin.RoomRepository.Conflict;
import com.resort.admin.RoomRepository.RoomOffer;
import com.resort.shared.ApiException;
import com.resort.shared.ErrorCode;
import com.resort.shared.MemberRepository;
import com.resort.shared.PriceCalculator;
import com.resort.shared.Room;
import com.resort.shared.RoomAvailability;
import com.resort.shared.RoomAvailabilityStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 搜房和房态管理的全部业务规则（Owner：成员 3）。页面只调接口，不自己算会员价、不自己判断冲突。
 *
 *  - searchRooms（FR-01 / FR-11）：只返回住宿期内每晚都可售、且间数够的房型；价格逐晚相加，会员 9 折只打一次。
 *  - updateRoom（FR-16 / FR-19 / FR-07）：改成 BLOCKED 且这天已经有人订时，第一次（confirmed=false）只返回受影响订单号、
 *    不写库；管理员确认（confirmed=true）后才写库，然后给每位受影响客人发一封通知，并推送 PMS。
 */
@Service
public class RoomService {

    private static final Logger log = LoggerFactory.getLogger(RoomService.class);

    /** 一次搜房 / 一次管理页查询最多覆盖的天数，防止一个请求扫上千天。 */
    static final int MAX_SEARCH_NIGHTS = 60;
    static final int MAX_GRID_DAYS = 31;

    private final RoomRepository roomRepository;
    private final MemberRepository memberRepository;
    private final MailSender mailSender;
    private final PmsInterface pmsInterface;
    private final Clock clock;
    private final PriceCalculator priceCalculator = new PriceCalculator();

    public RoomService(RoomRepository roomRepository, MemberRepository memberRepository,
                       MailSender mailSender, PmsInterface pmsInterface, Clock clock) {
        this.roomRepository = roomRepository;
        this.memberRepository = memberRepository;
        this.mailSender = mailSender;
        this.pmsInterface = pmsInterface;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ C-07 搜房

    /**
     * @param optionalMemberId 已登录会员的 ID；没登录传 null。会员资格今天有效时 appliedPrice = memberPrice。
     */
    public List<RoomOfferView> searchRooms(LocalDate checkIn, LocalDate checkOut, int roomCount, Integer optionalMemberId) {
        if (checkIn == null || checkOut == null || !checkOut.isAfter(checkIn)) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "退房日期必须晚于入住日期");
        }
        if (roomCount < 1) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "房间数至少为 1");
        }
        long nights = ChronoUnit.DAYS.between(checkIn, checkOut);
        if (nights > MAX_SEARCH_NIGHTS) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "一次最多预订 " + MAX_SEARCH_NIGHTS + " 晚，请缩短住宿日期");
        }
        if (checkIn.isBefore(LocalDate.now(clock))) return List.of();
        boolean activeMember = isActiveMember(optionalMemberId);

        List<RoomOfferView> result = new ArrayList<>();
        for (RoomOffer offer : roomRepository.searchOffers(checkIn, checkOut)) {
            if (offer.available() < roomCount) {
                continue;   // 间数不够的房型订不了，不展示
            }
            int price = priceCalculator.orderTotal(offer.nightlyPrices(), 1, false);
            int memberPrice = priceCalculator.orderTotal(offer.nightlyPrices(), 1, true);
            result.add(new RoomOfferView(offer.roomType(), price, memberPrice,
                    activeMember ? memberPrice : price, offer.available(), (int) nights,
                    priceCalculator.orderTotal(offer.nightlyPrices(), roomCount, false),
                    priceCalculator.orderTotal(offer.nightlyPrices(), roomCount, true)));
        }
        return result;
    }

    private boolean isActiveMember(Integer memberId) {
        if (memberId == null) {
            return false;
        }
        LocalDate today = LocalDate.now(clock);
        return memberRepository.findById(memberId).map(member -> member.isActiveOn(today)).orElse(false);
    }

    // ------------------------------------------------------------------ C-08 改房态 / 价格

    public UpdateRoomResult updateRoom(int roomId, LocalDate date, RoomAvailabilityStatus status, Integer ignoredPrice,
                                       boolean confirmed) {
        Room room = roomRepository.findRoom(roomId)
                .orElseThrow(() -> new ApiException(ErrorCode.VALIDATION_ERROR, "房间 " + roomId + " 不存在"));
        if (date.isBefore(LocalDate.now(clock))) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "不能修改今天以前的房态");
        }

        // 只有「改成不可用」才会和已有订单冲突；改价格不影响已下单的总价
        List<Conflict> conflicts = status == RoomAvailabilityStatus.BLOCKED
                ? roomRepository.findConflicts(roomId, date) : List.of();
        List<String> affected = conflicts.stream().map(Conflict::bookingNumber).toList();

        if (!conflicts.isEmpty() && !confirmed) {
            // FR-19：先提醒管理员，什么都不写
            return new UpdateRoomResult(affected, false, 0, 0);
        }

        int price = roomRepository.findAvailability(roomId, date).map(RoomAvailability::getPrice)
                .orElse(room.getStandardPrice());
        writeAvailability(roomId, date, status, price);

        int notified = 0;
        int failed = 0;
        for (Conflict conflict : conflicts) {
            MailTemplates.Mail mail = MailTemplates.roomChange(conflict.guestName(), conflict.bookingNumber(),
                    room.getRoomNumber(), date);
            if (mailSender.send(conflict.guestEmail(), mail.subject(), mail.body())) {
                notified++;
            } else {
                failed++;
                log.warn("room-change notice FAILED booking={} room={} date={}", conflict.bookingNumber(), roomId, date);
            }
        }

        try {
            pmsInterface.pushRoomChange(roomId, date, status.name(), price);
        } catch (RuntimeException e) {
            log.warn("PMS push failed for room {} on {}: {}", roomId, date, e.getMessage());   // best-effort
        }
        return new UpdateRoomResult(affected, true, notified, failed);
    }

    /** 两个管理员同时给同一新日期插行时，后一个会撞主键；这时再按更新处理一次。 */
    private void writeAvailability(int roomId, LocalDate date, RoomAvailabilityStatus status, int price) {
        try {
            roomRepository.upsertAvailability(roomId, date, status, price);
        } catch (DuplicateKeyException e) {
            roomRepository.upsertAvailability(roomId, date, status, price);
        }
    }

    @Transactional
    public Map<String, Object> updateDailyRate(RoomDtos.UpdateRateRequest request) {
        LocalDate date = request.date();
        if (date.isBefore(LocalDate.now(clock))) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "不能修改今天以前的房价");
        }
        String type = roomRepository.listRooms().stream().map(Room::getRoomType)
                .filter(request.roomType()::equals).findFirst()
                .orElseThrow(() -> new ApiException(ErrorCode.VALIDATION_ERROR, "未知房型"));
        List<Integer> available = roomRepository.findAvailableRoomIds(type, date, date.plusDays(1));
        if (available.isEmpty()) {
            throw new ApiException(ErrorCode.ROOM_UNAVAILABLE, "该房型当天没有可售房间");
        }
        roomRepository.saveDailyRate(type, date, request.price());
        return Map.of("roomType", type, "date", date, "price", request.price(), "available", available.size());
    }

    // ------------------------------------------------------------------ C-22 管理页房态表

    /** [from, to] 内每间房每天的房态、价格和占用订单。没有房态行的日期 status = null（未开放）。 */
    public List<RoomDayView> listRoomDays(LocalDate from, LocalDate to) {
        if (from == null || to == null || to.isBefore(from)) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "结束日期不能早于开始日期");
        }
        if (ChronoUnit.DAYS.between(from, to) + 1 > MAX_GRID_DAYS) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "一次最多查看 " + MAX_GRID_DAYS + " 天");
        }
        Map<String, RoomAvailability> availability = new HashMap<>();
        for (RoomAvailability day : roomRepository.listAvailability(from, to)) {
            availability.put(day.getRoomId() + "|" + day.getStayDate(), day);
        }
        LocalDate today = LocalDate.now(clock);
        Map<String, Integer> rates = new HashMap<>();
        for (var rate : roomRepository.listDailyRates(from, to)) {
            rates.put(rate.roomType() + "|" + rate.date(), rate.price());
        }
        Map<String, Object[]> occupied = new HashMap<>();
        for (Object[] row : roomRepository.listOccupancy(from, to, today)) {
            occupied.put(row[0] + "|" + row[1], row);
        }

        List<RoomDayView> days = new ArrayList<>();
        for (Room room : roomRepository.listRooms()) {
            for (LocalDate date = from; !date.isAfter(to); date = date.plusDays(1)) {
                String key = room.getRoomId() + "|" + date;
                RoomAvailability day = availability.get(key);
                Object[] stay = occupied.get(key);
                String status = day == null ? null : day.getStatus().name();
                if (date.isBefore(today)) {
                    boolean stayed = stay != null && ("CHECKED_IN".equals(stay[6]) || "CHECKED_OUT".equals(stay[6]));
                    status = stayed ? "STAYED" : "PAST";
                    if (!stayed) stay = null;
                }
                Integer rate = "AVAILABLE".equals(status) && stay == null
                        ? rates.get(room.getRoomType() + "|" + date) : null;
                days.add(new RoomDayView(room.getRoomId(), room.getRoomNumber(), room.getRoomType(), date,
                        status, rate,
                        stay == null ? null : (String) stay[2], stay == null ? null : (String) stay[3],
                        stay == null ? null : (LocalDate) stay[4], stay == null ? null : (LocalDate) stay[5],
                        stay == null ? null : (String) stay[6]));
            }
        }
        return days;
    }
}
