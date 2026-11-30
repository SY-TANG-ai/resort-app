/*
 * admin.js — 管理端页面（Owner：成员 3）。
 *
 * 约定：
 *  - 只通过 window.ResortApi.request 访问后端；api.js 归成员 2，本文件不修改它。
 *  - 冲突判断、会员价这些规则都在后端；页面只负责把结果说清楚。
 *  - 改成「不可售」时，后端第一次只返回受影响订单号（applied=false），页面把订单号列出来，
 *    管理员再点一次「确认」才带 confirmed=true 重发（FR-19）。
 *  - 每条提示都写清楚：发生了什么、这次操作有没有生效、下一步可以做什么。
 *  - 状态都用文字表示，颜色只是辅助；所有操作都是可见按钮，键盘可以完成全部流程。
 */
(function () {
    'use strict';

    var api = window.ResortApi;

    var BOOKING_STATUS_TEXT = {
        RESERVED: '已预订', CHECKED_IN: '已入住', CHECKED_OUT: '已退房', CANCELLED: '已取消'
    };

    /** 当前房态表的数据，以及等待确认的那次修改。 */
    var state = { days: [], pendingUpdate: null };

    function el(id) {
        return document.getElementById(id);
    }

    function escapeHtml(value) {
        return String(value === null || value === undefined ? '' : value)
            .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
    }

    function isoDate(date) {
        var local = new Date(date.getTime() - date.getTimezoneOffset() * 60000);
        return local.toISOString().slice(0, 10);
    }

    /** kind = ok / warn / error。消息区是 aria-live，读屏软件会读出来。 */
    function say(kind, text) {
        var box = el('admin-msg');
        box.className = 'message ' + kind;
        box.textContent = text;
    }

    function fail(action, envelope) {
        var code = envelope && envelope.error ? envelope.error.code : '';
        if (code === 'NOT_STAFF') {
            showLogin();
            say('error', action + '失败：登录已失效，操作没有生效。请重新登录管理员账号后再试。');
            return;
        }
        say('error', action + '失败：' + api.errorText(envelope) + '。这次操作没有生效，请检查后重试。');
    }

    // ---------------------------------------------------------------- 登录

    function showLogin() {
        el('login-section').hidden = false;
        el('staff-panel').hidden = true;
        el('logout-btn').hidden = true;
        el('staff-username').focus();
    }

    function showPanel() {
        el('login-section').hidden = true;
        el('staff-panel').hidden = false;
        el('logout-btn').hidden = false;
        loadRooms();
        loadBookings();
    }

    function login(event) {
        event.preventDefault();
        api.request('POST', '/api/staff/login', {
            username: el('staff-username').value.trim(),
            password: el('staff-password').value
        }).then(function (envelope) {
            el('staff-password').value = '';
            if (!api.isOk(envelope)) {
                say('error', '登录失败：账号或密码不正确，没有登录。请检查大小写后重新输入。');
                return;
            }
            say('ok', '已登录管理员账号。');
            showPanel();
        });
    }

    function logout() {
        api.request('POST', '/api/staff/logout').then(function () {
            say('ok', '已退出管理员登录。');
            showLogin();
        });
    }

    // ---------------------------------------------------------------- 房态表

    function statusOf(day) {
        if (day.bookingNo && day.status !== 'BLOCKED') {
            return { css: 'booked', text: '已订' };
        }
        if (day.status === 'AVAILABLE') {
            return { css: 'available', text: '可售' };
        }
        if (day.status === 'BLOCKED') {
            return { css: 'blocked', text: '不可售' };
        }
        return { css: 'closed', text: '未开放' };
    }

    function loadRooms(event) {
        if (event) {
            event.preventDefault();
        }
        var from = el('range-from').value;
        var to = el('range-to').value;
        api.request('GET', '/api/admin/rooms?from=' + encodeURIComponent(from) + '&to=' + encodeURIComponent(to))
            .then(function (envelope) {
                if (!api.isOk(envelope)) {
                    fail('查看房态', envelope);
                    return;
                }
                state.days = envelope.data;
                renderRoomGrid();
            });
    }

    function renderRoomGrid() {
        var rooms = [];
        var dates = [];
        var byKey = {};
        state.days.forEach(function (day) {
            if (rooms.indexOf(day.roomId) < 0) {
                rooms.push(day.roomId);
            }
            if (dates.indexOf(day.date) < 0) {
                dates.push(day.date);
            }
            byKey[day.roomId + '|' + day.date] = day;
        });

        var select = el('update-room');
        var selected = select.value;
        select.innerHTML = rooms.map(function (roomId) {
            var first = byKey[roomId + '|' + dates[0]];
            return '<option value="' + roomId + '">' + escapeHtml(first.roomNumber + '（' + first.roomType + '）') + '</option>';
        }).join('');
        if (selected) {
            select.value = selected;
        }

        var html = '<table><caption>每格：房态、当天价格、占用的订单号。点格子可填入下面的修改表单。</caption>'
            + '<thead><tr><th scope="col">房间</th>';
        dates.forEach(function (date) {
            html += '<th scope="col">' + escapeHtml(date) + '</th>';
        });
        html += '</tr></thead><tbody>';
        rooms.forEach(function (roomId) {
            var first = byKey[roomId + '|' + dates[0]];
            html += '<tr><th scope="row">' + escapeHtml(first.roomNumber) + '<br><span class="help-text">'
                + escapeHtml(first.roomType) + '</span></th>';
            dates.forEach(function (date) {
                var day = byKey[roomId + '|' + date];
                var s = statusOf(day);
                var label = first.roomNumber + ' ' + date + '：' + s.text
                    + (day.price ? '，' + day.price + ' 元' : '') + (day.bookingNo ? '，订单 ' + day.bookingNo : '');
                html += '<td class="cell"><button type="button" data-room="' + roomId + '" data-date="' + date + '"'
                    + ' aria-label="' + escapeHtml(label + '。点击修改') + '">'
                    + '<span class="status status-' + s.css + '">' + s.text + '</span>'
                    + (day.price ? '<span>¥' + escapeHtml(day.price) + '</span>' : '')
                    + (day.bookingNo ? '<span>' + escapeHtml(day.bookingNo) + '</span>' : '')
                    + '</button></td>';
            });
            html += '</tr>';
        });
        html += '</tbody></table>';
        el('room-grid').innerHTML = rooms.length ? html : '<p>没有房间数据。</p>';

        Array.prototype.forEach.call(el('room-grid').querySelectorAll('button[data-room]'), function (button) {
            button.addEventListener('click', function () {
                var day = byKey[button.getAttribute('data-room') + '|' + button.getAttribute('data-date')];
                el('update-room').value = String(day.roomId);
                el('update-date').value = day.date;
                el('update-status').value = day.status === 'BLOCKED' ? 'BLOCKED' : 'AVAILABLE';
                el('update-price').value = day.price || '';
                el('update-price').focus();
            });
        });
    }

    // ---------------------------------------------------------------- 改房态（FR-16 / FR-19）

    function submitUpdate(event) {
        event.preventDefault();
        var update = {
            roomId: el('update-room').value,
            body: {
                date: el('update-date').value,
                status: el('update-status').value,
                price: Number(el('update-price').value),
                confirmed: false
            }
        };
        sendUpdate(update);
    }

    function sendUpdate(update) {
        api.request('PATCH', '/api/rooms/' + encodeURIComponent(update.roomId) + '/availability', update.body)
            .then(function (envelope) {
                if (!api.isOk(envelope)) {
                    fail('修改房态', envelope);
                    return;
                }
                var result = envelope.data;
                if (!result.applied) {
                    showConflict(update, result.affectedBookings);
                    return;
                }
                hideConflict();
                var text = '已保存：' + update.body.date + ' 的房态和价格已更新。';
                if (result.affectedBookings.length) {
                    text += '已通知 ' + result.notified + ' 位客人';
                    if (result.notifyFailed) {
                        text += '，有 ' + result.notifyFailed + ' 封通知没发出去，请电话联系这些客人';
                    }
                    text += '。受影响订单：' + result.affectedBookings.join('、') + '。';
                }
                say(result.notifyFailed ? 'warn' : 'ok', text);
                loadRooms();
            });
    }

    function showConflict(update, bookings) {
        state.pendingUpdate = update;
        el('conflict-text').textContent = '这间房在 ' + update.body.date + ' 有 ' + bookings.length
            + ' 张订单。房态还没有修改。';
        el('conflict-list').innerHTML = bookings.map(function (no) {
            return '<li>' + escapeHtml(no) + '</li>';
        }).join('');
        el('conflict-box').hidden = false;
        say('warn', '需要确认：修改会影响 ' + bookings.length + ' 张订单，房态还没有修改。请在下方确认或取消。');
        el('conflict-confirm').focus();
    }

    function hideConflict() {
        state.pendingUpdate = null;
        el('conflict-box').hidden = true;
    }

    function confirmConflict() {
        if (!state.pendingUpdate) {
            return;
        }
        var update = state.pendingUpdate;
        update.body.confirmed = true;
        sendUpdate(update);
    }

    function cancelConflict() {
        hideConflict();
        say('ok', '已取消，这次修改没有生效。');
        el('update-status').focus();
    }

    // ---------------------------------------------------------------- 订单（FR-17 / FR-18 / FR-20）

    /** 列表里显示的列：后端给了哪些字段就显示哪些（FR-17 的字段由成员 2 的 C-12 提供）。 */
    var BOOKING_COLUMNS = [
        ['bookingNo', '订单号'], ['guest', '客人'], ['identityNumber', '证件号'], ['roomType', '房型'],
        ['roomCount', '间数'], ['checkIn', '入住'], ['checkOut', '退房'], ['source', '来源'],
        ['specialRequests', '特殊要求'], ['total', '总价（元）'], ['status', '状态']
    ];

    function loadBookings() {
        api.request('GET', '/api/admin/bookings').then(function (envelope) {
            if (!api.isOk(envelope)) {
                fail('加载订单', envelope);
                return;
            }
            renderBookings(envelope.data);
        });
    }

    function renderBookings(rows) {
        if (!rows.length) {
            el('booking-list').innerHTML = '<p>目前没有订单。</p>';
            return;
        }
        var columns = BOOKING_COLUMNS.filter(function (col) {
            return rows.some(function (row) { return row[col[0]] !== undefined; });
        });
        var html = '<table><caption>全部订单（共 ' + rows.length + ' 张）</caption><thead><tr>';
        columns.forEach(function (col) {
            html += '<th scope="col">' + col[1] + '</th>';
        });
        html += '<th scope="col">操作</th></tr></thead><tbody>';
        rows.forEach(function (row) {
            html += '<tr>';
            columns.forEach(function (col) {
                var value = row[col[0]];
                if (col[0] === 'status') {
                    html += '<td><span class="status status-' + escapeHtml(String(value).toLowerCase()) + '">'
                        + escapeHtml(BOOKING_STATUS_TEXT[value] || value) + '</span></td>';
                } else {
                    html += '<td>' + escapeHtml(value) + '</td>';
                }
            });
            html += '<td><button type="button" class="secondary" data-booking="' + escapeHtml(row.bookingNo) + '"'
                + ' aria-label="选择订单 ' + escapeHtml(row.bookingNo) + '">选择</button></td></tr>';
        });
        html += '</tbody></table>';
        el('booking-list').innerHTML = html;

        Array.prototype.forEach.call(el('booking-list').querySelectorAll('button[data-booking]'), function (button) {
            button.addEventListener('click', function () {
                el('op-booking').value = button.getAttribute('data-booking');
                el('op-status').focus();
            });
        });
    }

    function bookingNo() {
        var no = el('op-booking').value.trim();
        if (!no) {
            say('error', '请先填订单号（或在订单列表里点「选择」），操作没有执行。');
            el('op-booking').focus();
        }
        return no;
    }

    function updateStatus() {
        var no = bookingNo();
        if (!no) {
            return;
        }
        var status = el('op-status').value;
        api.request('PATCH', '/api/bookings/' + encodeURIComponent(no) + '/status', { status: status })
            .then(function (envelope) {
                if (!api.isOk(envelope)) {
                    fail('更新状态', envelope);
                    return;
                }
                say('ok', '订单 ' + no + ' 已改为「' + BOOKING_STATUS_TEXT[status] + '」。');
                loadBookings();
                loadRooms();
            });
    }

    function extendStay() {
        var no = bookingNo();
        var newCheckOut = el('op-checkout').value;
        if (!no) {
            return;
        }
        if (!newCheckOut) {
            say('error', '请先选择新的退房日期，延住没有执行。');
            el('op-checkout').focus();
            return;
        }
        api.request('PATCH', '/api/bookings/' + encodeURIComponent(no) + '/extend', { newCheckOut: newCheckOut })
            .then(function (envelope) {
                if (!api.isOk(envelope)) {
                    fail('延住', envelope);
                    return;
                }
                say('ok', '订单 ' + no + ' 已延住，新的退房日期是 ' + envelope.data.checkOut + '。');
                loadBookings();
                loadRooms();
            });
    }

    function refund() {
        var no = bookingNo();
        if (!no) {
            return;
        }
        var amount = Number(el('op-refund-amount').value);
        var reason = el('op-refund-reason').value.trim() || '管理员退款';
        if (!amount || amount < 1) {
            say('error', '请填写大于 0 的退款金额，退款没有执行。');
            el('op-refund-amount').focus();
            return;
        }
        api.request('POST', '/api/bookings/' + encodeURIComponent(no) + '/refund', { amount: amount, reason: reason })
            .then(function (envelope) {
                if (!api.isOk(envelope)) {
                    fail('退款', envelope);
                    return;
                }
                say('ok', '已为订单 ' + no + ' 退款 ' + envelope.data.amount + ' 元（退款编号 ' + envelope.data.refundId + '）。');
                el('op-refund-amount').value = '';
            });
    }

    // ---------------------------------------------------------------- 启动

    function init() {
        var today = new Date();
        el('range-from').value = isoDate(today);
        el('range-to').value = isoDate(new Date(today.getTime() + 6 * 86400000));
        el('update-date').min = isoDate(today);

        el('login-form').addEventListener('submit', login);
        el('logout-btn').addEventListener('click', logout);
        el('range-form').addEventListener('submit', loadRooms);
        el('update-form').addEventListener('submit', submitUpdate);
        el('conflict-confirm').addEventListener('click', confirmConflict);
        el('conflict-cancel').addEventListener('click', cancelConflict);
        el('reload-bookings').addEventListener('click', loadBookings);
        el('op-status-btn').addEventListener('click', updateStatus);
        el('op-extend-btn').addEventListener('click', extendStay);
        el('op-refund-btn').addEventListener('click', refund);
        el('booking-form').addEventListener('submit', function (event) { event.preventDefault(); });

        // 已经登录过（session 还在）就直接进管理面板，否则显示登录表单
        api.request('GET', '/api/admin/bookings').then(function (envelope) {
            if (api.isOk(envelope)) {
                showPanel();
            } else {
                showLogin();
            }
        });
    }

    document.addEventListener('DOMContentLoaded', init);
})();
