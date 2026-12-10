/*
 * Customer 页面公共调用层（开发阶段 B-6 冻结）。
 *
 * 冻结的口径（api-contract.md §1.1 / §1.2）：
 *   1) 全站唯一的 fetch 出口就是 ResortApi.request；页面脚本不得自己 fetch。
 *   2) 后端恒返回三字段 envelope { ok, data, error }：成功 ok=true / data 有值 / error=null；
 *      业务失败仍可能是 HTTP 200（无房、金额不符……），所以判定成功只看 ok，不看状态码。
 *   3) 失败一律读 error.code（契约 §1.6）与 error.message，不解析 Java 报错原文。
 *   4) 会员 / 管理员身份靠服务端 session cookie，所以必须 credentials: 'same-origin'。
 *
 * 阶段 D 只在这层之上加倒计时与 2.5s 轮询，不改这里的函数名与签名。
 */
window.ResortApi = (function () {
    'use strict';

    /** 一条请求：method + path（+ 可选 JSON body），返回归一化的 { ok, data, error }。 */
    async function request(method, path, body) {
        var init = {
            method: method,
            credentials: 'same-origin'   // 带 JSESSIONID，会员价 / 管理端权限都靠它
        };
        if (body !== undefined && body !== null) {
            init.headers = { 'Content-Type': 'application/json' };
            init.body = JSON.stringify(body);
        }

        var response;
        try {
            response = await fetch(path, init);
        } catch (e) {
            // 网络断了 / 服务没起来：也归一成同一形状，页面只认 ok/data/error
            return { ok: false, data: null, error: { code: 'NETWORK_ERROR', message: 'Could not connect to the server' } };
        }

        var envelope;
        try {
            envelope = await response.json();
        } catch (e) {
            return {
                ok: false, data: null,
                error: { code: 'INTERNAL_ERROR', message: 'Unexpected server response (HTTP ' + response.status + ')' }
            };
        }

        // 兜底：万一后端漏了三字段（不该发生），补齐后再交给页面
        if (typeof envelope.ok !== 'boolean') {
            envelope.ok = false;
            envelope.data = envelope.data === undefined ? null : envelope.data;
            envelope.error = envelope.error || { code: 'INTERNAL_ERROR', message: 'Unexpected response format' };
        }
        return envelope;
    }

    /** 成功判定只看 ok。 */
    function isOk(envelope) {
        return !!envelope && envelope.ok === true;
    }

    /** 给页面用的文案：契约要求包含「发生了什么 + 操作是否生效 + 下一步」（阶段 D 细化）。 */
    var errorMessages = {
        AMOUNT_MISMATCH: 'The payment amount does not match the total',
        INVALID_PAYMENT_METHOD: 'This payment method is unavailable',
        QUOTE_CHANGED: 'The price changed. Review the updated total before paying',
        ROOM_UNAVAILABLE: 'The room is unavailable for the selected dates',
        BOOKING_NOT_FOUND: 'Booking not found',
        MEMBER_NOT_FOUND: 'Member account not found',
        ALREADY_MEMBER: 'Your membership is already active',
        NOT_MEMBER: 'An active membership is required',
        DUPLICATE_EMAIL: 'This email is already registered',
        INVALID_CREDENTIALS: 'Incorrect username, email or password',
        EMAIL_NOT_VERIFIED: 'Verify your email before signing in',
        INVALID_ACCOUNT_CODE: 'The email code is invalid or expired',
        NOT_LOGGED_IN: 'Sign-in is required',
        NOT_STAFF: 'Staff sign-in is required',
        ROOM_CONFLICT: 'The requested dates conflict with an existing booking',
        CONFIRMATION_REQUIRED: 'Confirmation is required',
        PAYMENT_NOT_ALLOWED: 'This booking is not awaiting payment or its payment window has expired',
        PAYMENT_NOT_FOUND: 'Payment record not found',
        REFUND_NOT_ALLOWED: 'This payment is not eligible for a refund',
        BOOKING_NOT_CANCELLABLE: 'This booking cannot be cancelled',
        VALIDATION_ERROR: 'Some of the information entered is invalid',
        NOT_FOUND: 'The requested resource was not found',
        METHOD_NOT_ALLOWED: 'The requested operation is unavailable',
        NETWORK_ERROR: 'Could not connect to the server',
        INTERNAL_ERROR: 'The server could not complete the request'
    };

    function errorText(envelope, fallback) {
        var code = envelope && envelope.error && envelope.error.code;
        return Object.hasOwn(errorMessages, code)
            ? errorMessages[code]
            : (fallback || 'The request could not be completed');
    }

    /* ---- 冻结的公共调用方式：一个方法 = 契约 §4 的一条端点 ---- */

    /** C-07 搜房（搜索页用；允许匿名，命中会员时返回 memberPrice）。 */
    function searchRooms(checkIn, checkOut, roomCount) {
        var query = '?checkIn=' + encodeURIComponent(checkIn)
            + '&checkOut=' + encodeURIComponent(checkOut)
            + '&roomCount=' + encodeURIComponent(roomCount);
        return request('GET', '/api/rooms/search' + query);
    }

    /** C-09 下单（登录时自动带 session，享受会员价）。 */
    function createBooking(payload) {
        return request('POST', '/api/bookings', payload);
    }

    /** C-10 查单：订单号 + 证件号必须同时给。 */

    function getBooking(bookingNo) {
        return request('GET', '/api/bookings/' + encodeURIComponent(bookingNo));
    }

    /** C-11 取消订单。 */
    function cancelBooking(bookingNo) {
        return request('POST', '/api/bookings/' + encodeURIComponent(bookingNo) + '/cancel');
    }

    /** C-14 支付（dev 走主动查询，结果为 processed）。 */
    function payBooking(bookingNo, amount) {
        return request('POST', '/api/payments', { bookingNo: bookingNo, method: 'Alipay', amount: amount });
    }

    /** C-15 主动查询支付结果（阶段 D 的倒计时轮询用这个）。 */
    function queryPayment(paymentId) {
        return request('GET', '/api/payments/' + encodeURIComponent(paymentId) + '/query');
    }

    /** C-02 会员登录：成功后 session 里有 memberId，后续下单自动按会员价。 */
    function login(email, password) {
        return request('POST', '/api/account/login', { email: email, password: password });
    }

    return {
        request: request,
        isOk: isOk,
        errorText: errorText,
        searchRooms: searchRooms,
        getRoomType: function (roomType) {
            return request('GET', '/api/room-types/' + encodeURIComponent(roomType));
        },
        createBooking: createBooking,
        getBooking: getBooking,
        listMyBookings: function () { return request('GET', '/api/bookings'); },
        cancelBooking: cancelBooking,
        payBooking: payBooking,
        queryPayment: queryPayment,
        login: login
    };
})();
