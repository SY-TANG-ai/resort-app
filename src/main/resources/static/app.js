/*
 * Customer 页面入口（开发阶段 B-6 冻结，阶段 D 填交互）。
 *
 * 冻结的是「页面怎么启动、路由怎么切、状态放在哪、错误怎么显示」这四件事；
 * 阶段 D 在 TODO(D) 处补：搜房表单与结果列表、下单、支付、查单 / 取消 / 延住，
 * 以及两个定时器——房态 2.5 秒轮询、15 分钟支付倒计时。
 *
 * 约定（不许破坏）：
 *   - 所有后端调用只在 ResortApi（api.js）里做，本文件不出现 fetch。
 *   - 页面状态集中在 state；渲染函数都是 render*，只读 state。
 *   - 错误提示统一走 showError：文案必须写「发生了什么 + 有没有生效 + 下一步」。
 *   - 所有定时器都登记在 state 上，切路由时由 stopTimers() 统一清掉，避免多个轮询叠加。
 */
(function () {
    'use strict';

    var api = window.ResortApi;

    /** 未付款订单的存活窗口：与后端 15 分钟自动取消 job 保持一致（契约 §6.3）。 */
    var PAYMENT_WINDOW_MS = 15 * 60 * 1000;

    /** 房态轮询间隔（开发指南阶段 D：2.5 秒）。 */
    var POLL_INTERVAL_MS = 2500;

    /** 页面状态：阶段 D 的倒计时、轮询句柄都挂在这里。 */
    var state = {
        route: 'search',        // search / booking / myOrder
        queries: null,          // 上一次搜房条件
        rooms: [],              // 搜房结果
        lastBooking: null,      // 最近一次下单返回 { bookingNo, status, total }
        payment: null,          // 最近一次支付返回 { paymentId, processed, amount }
        timer: null,            // 15 分钟支付倒计时句柄（阶段 D）
        poller: null,           // 2.5s 房态刷新句柄（阶段 D）
        deadline: null,         // 倒计时截止时间戳（毫秒）
        pendingRoomType: null,  // 点了「预订」的房间类型
        bookingNo: null,        // 查单用的订单号
        identityNumber: null    // 查单 / 取消用的证件号
    };

    /** 路由表：hash -> 渲染函数。 */
    var routes = {
        'search': renderSearch,
        'booking': renderBooking,
        'myOrder': renderMyOrder
    };

    function navigate(route) {
        if (!routes[route]) {
            route = 'search';
        }
        state.route = route;
        stopTimers();
        routes[route]();
    }

    /* ---- DOM 小工具 ---- */

    function root() {
        return document.getElementById('app');
    }

    function el(id) {
        return document.getElementById(id);
    }

    function escapeHtml(value) {
        return String(value === null || value === undefined ? '' : value)
            .replace(/&/g, '&amp;')
            .replace(/</g, '&lt;')
            .replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;');
    }

    function value(id) {
        var node = el(id);
        return node ? node.value.trim() : '';
    }

    /* ---- 渲染（阶段 D 填真实交互） ---- */

    function renderSearch() {
        root().innerHTML = ''
            + '<section>'
            + '  <h2>搜房</h2>'
            + '  <form id="search-form">'
            + '    <label>入住 <input id="checkIn" type="date" required></label>'
            + '    <label>退房 <input id="checkOut" type="date" required></label>'
            + '    <label>房间数 <input id="roomCount" type="number" min="1" value="1" required></label>'
            + '    <button type="submit">查询</button>'
            + '  </form>'
            + '  <p id="search-msg"></p>'
            + '  <div id="room-list"></div>'
            + '</section>'
            + '<section>'
            + '  <h3>填写客人信息并下单</h3>'
            + '  <form id="booking-form">'
            + '    <label>姓名 <input id="g-name" required></label>'
            + '    <label>证件号 <input id="g-identity" required></label>'
            + '    <label>电话 <input id="g-phone" required></label>'
            + '    <label>邮箱 <input id="g-email" type="email" required></label>'
            + '    <label>房型 <select id="g-roomType"></select></label>'
            + '    <label>特殊要求 <input id="g-requests"></label>'
            + '    <button type="submit">提交预订</button>'
            + '  </form>'
            + '  <p id="booking-msg"></p>'
            + '</section>';

        populateRoomTypeSelect();

        el('search-form').addEventListener('submit', function (event) {
            event.preventDefault();
            doSearch();
        });
        el('booking-form').addEventListener('submit', function (event) {
            event.preventDefault();
            doCreateBooking();
        });

        // 回到搜房页时回显上次条件与结果，并重新开始轮询
        if (state.queries) {
            applyQueriesToForm();
            renderRoomList();
            startPoller();
        }
    }

    /** 把上次搜房条件写回表单（切路由回来时不会丢）。 */
    function applyQueriesToForm() {
        if (!state.queries) {
            return;
        }
        el('checkIn').value = state.queries.checkIn;
        el('checkOut').value = state.queries.checkOut;
        el('roomCount').value = state.queries.roomCount;
    }

    function renderBooking() {
        var b = state.lastBooking;
        if (!b) {
            root().innerHTML = '<section><h2>预订</h2><p>还没有待支付订单，请先去搜房下单。</p></section>';
            return;
        }
        root().innerHTML = ''
            + '<section>'
            + '  <h2>预订已创建</h2>'
            + '  <p>订单号 <code>' + escapeHtml(b.bookingNo) + '</code>，状态 '
            + escapeHtml(b.status) + '，应付 <strong>¥' + escapeHtml(b.total) + '</strong></p>'
            + '  <p id="countdown"></p>'
            + '  <button id="pay-btn" type="button">立即支付（Alipay）</button>'
            + '  <p id="pay-msg"></p>'
            + '</section>';

        el('pay-btn').addEventListener('click', doPay);
        startCountdown();
    }

    function renderMyOrder() {
        root().innerHTML = ''
            + '<section>'
            + '  <h2>我的订单</h2>'
            + '  <form id="order-form">'
            + '    <label>订单号 <input id="o-no" required></label>'
            + '    <label>证件号 <input id="o-identity" required></label>'
            + '    <button type="submit">查询</button>'
            + '  </form>'
            + '  <p id="order-msg"></p>'
            + '  <div id="order-detail"></div>'
            + '</section>'
            + '<section id="order-actions" style="display:none">'
            + '  <h3>取消</h3>'
            + '  <button id="cancel-btn" type="button">取消订单</button>'
            + '  <h3>延住</h3>'
            + '  <form id="extend-form">'
            + '    <label>新退房日期 <input id="e-checkOut" type="date" required></label>'
            + '    <button type="submit">提交延住</button>'
            + '  </form>'
            + '</section>'
            + '<p id="action-msg"></p>';

        el('order-form').addEventListener('submit', function (event) {
            event.preventDefault();
            doQuery();
        });
        el('cancel-btn').addEventListener('click', doCancel);
        el('extend-form').addEventListener('submit', function (event) {
            event.preventDefault();
            doExtend();
        });
    }

    /* ---- 搜房与房态 2.5 秒轮询 ---- */

    function doSearch() {
        var checkIn = value('checkIn');
        var checkOut = value('checkOut');
        var roomCount = value('roomCount');
        state.queries = { checkIn: checkIn, checkOut: checkOut, roomCount: roomCount };

        api.searchRooms(checkIn, checkOut, roomCount).then(function (envelope) {
            if (!api.isOk(envelope)) {
                showError(el('search-msg'), envelope, '查询房间失败', '请检查日期与房间数后重试。');
                return;
            }
            state.rooms = envelope.data || [];
            el('search-msg').textContent = state.rooms.length === 0 ? '所选日期没有可订房间。' : '';
            renderRoomList();
            populateRoomTypeSelect();
            startPoller();
        });
    }

    function renderRoomList() {
        var list = el('room-list');
        if (!list) {
            return;
        }
        if (state.rooms.length === 0) {
            list.innerHTML = '';
            return;
        }
        var html = '<table><thead><tr><th>房型</th><th>原价</th><th>会员价</th><th>可订</th><th></th></tr></thead><tbody>';
        state.rooms.forEach(function (room) {
            html += '<tr><td>' + escapeHtml(room.roomType) + '</td>'
                + '<td>¥' + escapeHtml(room.price) + '</td>'
                + '<td>¥' + escapeHtml(room.memberPrice) + '</td>'
                + '<td>' + escapeHtml(room.available) + '</td>'
                + '<td><button type="button" class="book-btn" data-room-type="' + escapeHtml(room.roomType) + '">预订</button></td></tr>';
        });
        html += '</tbody></table>';
        list.innerHTML = html;

        Array.prototype.forEach.call(list.querySelectorAll('.book-btn'), function (button) {
            button.addEventListener('click', function () {
                state.pendingRoomType = button.getAttribute('data-room-type');
                var select = el('g-roomType');
                if (select) {
                    select.value = state.pendingRoomType;
                }
                el('g-name').focus();
            });
        });
    }

    function populateRoomTypeSelect() {
        var select = el('g-roomType');
        if (!select) {
            return;
        }
        var types = state.rooms.map(function (room) {
            return room.roomType;
        });
        if (types.length === 0) {
            select.innerHTML = '<option value="">（先查询房间）</option>';
            return;
        }
        select.innerHTML = types.map(function (type) {
            return '<option value="' + escapeHtml(type) + '">' + escapeHtml(type) + '</option>';
        }).join('');
        if (state.pendingRoomType && types.indexOf(state.pendingRoomType) >= 0) {
            select.value = state.pendingRoomType;
        }
    }

    /** 2.5 秒刷新一次房态：只重画结果表，不动表单，避免把用户输入冲掉。 */
    function startPoller() {
        if (!state.queries) {
            return;
        }
        state.poller = setInterval(function () {
            var q = state.queries;
            api.searchRooms(q.checkIn, q.checkOut, q.roomCount).then(function (envelope) {
                if (!api.isOk(envelope)) {
                    return;   // 轮询失败不弹错，等下一次
                }
                state.rooms = envelope.data || [];
                if (state.route === 'search') {
                    renderRoomList();
                }
            });
        }, POLL_INTERVAL_MS);
    }

    /* ---- 下单与支付 ---- */

    function doCreateBooking() {
        var payload = {
            name: value('g-name'),
            identityNumber: value('g-identity'),
            phone: value('g-phone'),
            email: value('g-email'),
            roomType: value('g-roomType'),
            checkIn: state.queries ? state.queries.checkIn : '',
            checkOut: state.queries ? state.queries.checkOut : '',
            roomCount: state.queries ? Number(state.queries.roomCount) : 1,
            specialRequests: value('g-requests')
        };
        if (!payload.roomType || !payload.checkIn || !payload.checkOut) {
            passThroughError(el('booking-msg'), null, '请先查询可用房间再下单', '回到上面的搜房表单查询房间。');
            return;
        }

        api.createBooking(payload).then(function (envelope) {
            if (!api.isOk(envelope)) {
                passThroughError(el('booking-msg'), envelope, '下单失败', '换个日期或房型再试。');
                return;
            }
            state.lastBooking = envelope.data;
            state.deadline = Date.now() + PAYMENT_WINDOW_MS;
            navigate('booking');
        });
    }

    function doPay() {
        var b = state.lastBooking;
        api.payBooking(b.bookingNo, b.total).then(function (envelope) {
            if (!api.isOk(envelope)) {
                passThroughError(el('pay-msg'), envelope, '支付失败', '可稍后在本页重试，或到「我的订单」查询。');
                return;
            }
            state.payment = envelope.data;
            stopTimers();
            window.alert('支付成功：订单 ' + b.bookingNo + ' 已确认。');
            navigate('myOrder');
        });
    }

    /** 15 分钟支付倒计时：到点提醒订单会被自动取消；轮询提交在支付按钮上手动触发。 */
    function startCountdown() {
        tickCountdown();
        state.timer = setInterval(tickCountdown, 1000);
    }

    function tickCountdown() {
        var node = el('countdown');
        if (!node || !state.deadline) {
            return;
        }
        var remain = state.deadline - Date.now();
        if (remain <= 0) {
            clearInterval(state.timer);
            state.timer = null;
            node.textContent = '已超过 15 分钟，未付款订单将被系统自动取消。';
            return;
        }
        var totalSeconds = Math.floor(remain / 1000);
        var minutes = String(Math.floor(totalSeconds / 60)).padStart(2, '0');
        var seconds = String(totalSeconds % 60).padStart(2, '0');
        node.textContent = '请在 ' + minutes + ':' + seconds + ' 内完成支付，超时订单会被自动取消。';
    }

    /* ---- 查单 / 取消 / 延住 ---- */

    function doQuery() {
        var no = value('o-no');
        var identity = value('o-identity');
        api.getBooking(no, identity).then(function (envelope) {
            if (!api.isOk(envelope)) {
                showError(el('order-msg'), envelope, '查询订单失败', '请核对订单号与证件号后重试。');
                el('order-detail').innerHTML = '';
                el('order-actions').style.display = 'none';
                return;
            }
            state.bookingNo = no;
            state.identityNumber = identity;
            var d = envelope.data;
            el('order-msg').textContent = '';
            el('order-detail').innerHTML = '<p>订单号 <code>' + escapeHtml(d.bookingNo) + '</code>，房型 '
                + escapeHtml(d.roomType) + '，状态 <strong>' + escapeHtml(d.status) + '</strong>，应付 ¥'
                + escapeHtml(d.total) + '，' + escapeHtml(d.checkIn) + ' ~ ' + escapeHtml(d.checkOut) + '</p>';
            el('order-actions').style.display = 'block';
        });
    }

    function doCancel() {
        if (!state.bookingNo) {
            passThroughError(el('action-msg'), null, '还没有查到订单', '先在上面查询订单再取消。');
            return;
        }
        api.cancelBooking(state.bookingNo, state.identityNumber).then(function (envelope) {
            if (!api.isOk(envelope)) {
                passThroughError(el('action-msg'), envelope, '取消失败', '只有 RESERVED 状态的订单能取消。');
                return;
            }
            el('action-msg').textContent = '订单 ' + state.bookingNo + ' 已取消，房晚已释放。';
        });
    }

    function doExtend() {
        if (!state.bookingNo) {
            passThroughError(el('action-msg'), null, '还没有查到订单', '先在上面查询订单再延住。');
            return;
        }
        api.extendStay(state.bookingNo, value('e-checkOut')).then(function (envelope) {
            if (!api.isOk(envelope)) {
                passThroughError(el('action-msg'), envelope, '延住失败', '新退房日要晚于当前退房日，且期间房间要有空。');
                return;
            }
            el('action-msg').textContent = '延住成功，新退房日期 ' + envelope.data.checkOut + '。';
        });
    }

    /* ---- 统一错误提示 ---- */

    /**
     * 错误文案三要素（开发指南阶段 D）：发生了什么 + 操作是否生效 + 下一步。
     * 后端可能把「下一步」写进 error.message（如延住冲突时），这里只在它之外补足另外两句，
     * 不去改写后端给的原文。
     */
    function passThroughError(container, envelope, fallback, next) {
        var what = api.errorText(envelope, fallback);
        var text = '发生了什么：' + what + '。是否生效：本次操作未生效。下一步：' + (next || '请稍后重试。');
        if (container) {
            container.textContent = text;
        } else {
            window.alert(text);
        }
    }

    function showError(container, envelope, fallback) {
        passThroughError(container, envelope, fallback, null);
    }

    /* ---- 生命周期 ---- */

    function stopTimers() {
        if (state.timer) {
            clearInterval(state.timer);
            state.timer = null;
        }
        if (state.poller) {
            clearInterval(state.poller);
            state.poller = null;
        }
    }

    function init() {
        window.addEventListener('hashchange', function () {
            navigate(location.hash.replace('#/', '') || 'search');
        });
        navigate(location.hash.replace('#/', '') || 'search');
    }

    /** 冻结的公共入口：阶段 D/E 只往里加，不改名。 */
    window.ResortApp = {
        init: init,
        navigate: navigate,
        state: state,
        routes: routes,
        showError: showError,
        stopTimers: stopTimers
    };

    document.addEventListener('DOMContentLoaded', init);
})();
