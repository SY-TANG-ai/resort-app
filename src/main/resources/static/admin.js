/*
 * admin.js — 管理端页面（Owner：成员 3).
 *
 * 约定：
 *  - 只通过 window.ResortApi.request 访问后端；api.js 归成员 2，本文件不修改它.
 *  - 冲突判断, 会员价这些规则都在后端；页面只负责把结果说清楚.
 *  - 改成「Blocked」时，后端第一次只返回受影响Booking reference（applied=false），页面把Booking reference列出来，
 *    管理员再点一次「确认」才带 confirmed=true 重发（FR-19).
 *  - 每条提示都写清楚：发生了什么, 这次Action有没有生效, 下一步可以做什么.
 *  - Status都用文字表示，颜色只是辅助；所有Action都是可见按钮，键盘可以完成全部流程.
 */
(function () {
    'use strict';

    var api = window.ResortApi;

    var BOOKING_STATUS_TEXT = {
        RESERVED: 'Reserved', CHECKED_IN: 'Checked in', CHECKED_OUT: 'Checked out', CANCELLED: 'Cancelled'
    };

    /** 当前房态表的数据，以及等待确认的那次修改. */
    var state = { days: [], bookings: [], payments: [], paymentRequest: null, editingRoom: null, pendingUpdate: null, roomRequest: null };

    function el(id) {
        return document.getElementById(id);
    }

    function escapeHtml(value) {
        return String(value === null || value === undefined ? '' : value)
            .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
    }

    /** kind = ok / warn / error.消息区是 aria-live，读屏软件会读出来. */
    function say(kind, text) {
        var box = el('admin-msg');
        box.className = 'message ' + kind;
        box.textContent = text;
        if (el('room-editor').open) el('update-message').textContent = text;
        if (el('booking-editor').open) el('booking-message').textContent = text;
    }

    function fail(action, envelope) {
        var code = envelope && envelope.error ? envelope.error.code : '';
        if (code === 'NOT_STAFF') {
            showLogin();
            say('error', action + ' failed. Your staff session expired. Sign in and try again.');
            return;
        }
        say('error', action + ' failed. ' + api.errorText(envelope) + ' No changes were saved. Check your details and try again.');
    }

    // ---------------------------------------------------------------- 登录

    function showSession(message, signedIn) {
        var banner = el('admin-session');
        banner.hidden = !message;
        banner.classList.toggle('signed-out', !signedIn);
        banner.textContent = message || '';
    }

    function showLogin(message) {
        ['conflict-box', 'room-editor', 'booking-editor'].forEach(function (id) { el(id).close(); });
        state.pendingUpdate = null;
        state.roomRequest = null;
        state.days = [];
        state.bookings = [];
        state.payments = [];
        state.paymentRequest = null;
        el('payment-list').replaceChildren();
        el('payment-summary').textContent = '';
        showSession(message, false);
        el('signin-link').hidden = false;
        el('login-section').hidden = false;
        el('staff-panel').hidden = true;
        el('logout-btn').hidden = true;
        el('staff-username').focus();
    }

    function showPanel(staffName) {
        el('login-section').hidden = true;
        el('staff-panel').hidden = false;
        el('logout-btn').hidden = false;
        showSession('Signed in as ' + staffName + '.', true);
        el('signin-link').hidden = true;
        showWorkspace('rooms');
    }

    function login(event) {
        event.preventDefault();
        api.request('POST', '/api/staff/login', {
            username: el('staff-username').value.trim(),
            password: el('staff-password').value
        }).then(function (envelope) {
            el('staff-password').value = '';
            if (!api.isOk(envelope)) {
                say('error', 'Sign-in failed. Check your username and password and try again.');
                return;
            }
            el('admin-msg').textContent = '';
            showPanel(envelope.data.staffName);
        });
    }

    function logout() {
        api.request('POST', '/api/staff/logout').then(function (envelope) {
            if (!api.isOk(envelope)) { fail('Sign-out', envelope); return; }
            el('admin-msg').textContent = '';
            showLogin('Signed out.');
        });
    }

    function showWorkspace(view) {
        var panels = { rooms: loadRooms, bookings: loadBookings, payments: loadPayments };
        Object.keys(panels).forEach(function (panel) {
            el(panel + '-view').hidden = panel !== view;
            el(panel + '-tab').setAttribute('aria-pressed', String(panel === view));
        });
        panels[view]();
    }

    function updateTypeFilter(id, rows) {
        var select = el(id);
        var selected = select.value;
        var types = Array.from(new Set(rows.map(function (row) { return row.roomType; }).filter(Boolean))).sort();
        select.innerHTML = '<option value="">All types</option>' + types.map(function (type) {
            return '<option>' + escapeHtml(type) + '</option>';
        }).join('');
        select.value = types.includes(selected) ? selected : '';
    }

    // ---------------------------------------------------------------- 房态表

    function statusOf(day) {
        if (day.status === 'STAYED') return { css: 'stayed', text: 'Stayed' };
        if (day.status === 'PAST') return { css: 'past', text: 'Past' };
        if (day.bookingNo && day.status !== 'BLOCKED') {
            return { css: 'booked', text: day.bookingStatus === 'CHECKED_IN' ? 'Checked in' : 'Booked' };
        }
        if (day.status === 'AVAILABLE') {
            return { css: 'available', text: 'Available' };
        }
        if (day.status === 'BLOCKED') {
            return { css: 'blocked', text: 'Blocked' };
        }
        return { css: 'closed', text: 'Closed' };
    }

    function loadRooms(event) {
        if (event) event.preventDefault();
        var field = el('range-from');
        var date = field.value;
        if (!window.ResortDate.parse(date)) {
            field.setCustomValidity('Enter a valid date as YYYY-MM-DD.');
            field.reportValidity();
            return;
        }
        var queryDate = encodeURIComponent(date);
        var request = api.request('GET', '/api/admin/rooms?from=' + queryDate + '&to=' + queryDate);
        state.roomRequest = request;
        state.days = [];
        el('bulk-rate-form').hidden = true;
        el('room-grid').textContent = 'Loading rooms…';
        request.then(function (envelope) {
            if (state.roomRequest !== request) return;
            if (!api.isOk(envelope)) {
                el('room-grid').textContent = 'Room availability could not be loaded.';
                fail('Availability lookup', envelope);
                return;
            }
            state.days = envelope.data;
            updateTypeFilter('room-type', state.days);
            var available = state.days.filter(function (day) { return statusOf(day).css === 'available'; });
            updateTypeFilter('bulk-room-type', available);
            el('bulk-room-type').options[0].textContent = 'Select room type';
            el('bulk-rate-date').textContent = 'Applies to all available rooms on ' + date;
            el('bulk-rate-form').hidden = available.length === 0;
            renderRoomGrid();
        });
    }

    function floorNumber(roomNumber) {
        var match = /(?:^|[^0-9])([1-9][0-9]*)[0-9]{2}$/.exec(roomNumber);
        return match ? Number(match[1]) : null;
    }

    function renderRoomGrid() {
        var status = el('room-status').value;
        var type = el('room-type').value;
        var floors = new Map();
        state.days.forEach(function (day) {
            if ((status && statusOf(day).css !== status) || (type && day.roomType !== type)) return;
            var floor = floorNumber(day.roomNumber);
            if (!floors.has(floor)) floors.set(floor, []);
            floors.get(floor).push(day);
        });
        var order = Array.from(floors.keys()).sort(function (a, b) {
            return (a ?? Infinity) - (b ?? Infinity);
        });
        el('room-grid').innerHTML = order.map(function (floor) {
            var heading = floor === null ? 'Floor not specified' : 'Floor ' + floor;
            var rooms = floors.get(floor).sort(function (a, b) {
                return a.roomNumber.localeCompare(b.roomNumber, 'en', { numeric: true });
            });
            return '<section class="admin-floor"><h2>' + heading + '</h2><div class="admin-room-cards">'
                + rooms.map(renderRoomCard).join('') + '</div></section>';
        }).join('') || '<p>No rooms match the filters.</p>';
    }

    function renderRoomCard(day) {
        var status = statusOf(day);
        var historical = status.css === 'past' || status.css === 'stayed';
        var rate = day.price == null ? '' : '¥' + escapeHtml(day.price);
        var stay = day.guestName ? '<span class="admin-room-guest">' + escapeHtml(day.guestName) + '</span>'
            + '<span>' + escapeHtml(day.checkIn) + ' – ' + escapeHtml(day.checkOut) + '</span>' : '';
        return '<button type="button" class="admin-room-card is-' + status.css + '" data-room="' + day.roomId
            + '"' + (historical ? ' disabled' : ' aria-haspopup="dialog"') + '><strong>' + escapeHtml(day.roomNumber) + '</strong><span>'
            + escapeHtml(day.roomType) + '</span><span class="admin-room-rate"><b>' + status.text
            + '</b><span>' + rate + '</span></span>' + stay + '</button>';
    }

    async function updateBulkRate(event) {
        event.preventDefault();
        var form = event.currentTarget;
        var button = form.querySelector('button[type="submit"]');
        var day = state.days[0];
        if (!day || button.disabled) return;
        button.disabled = true;
        try {
            var response = await api.request('PATCH', '/api/admin/room-rates', {
                date: day.date, roomType: el('bulk-room-type').value, price: Number(el('bulk-rate').value)
            });
            if (!api.isOk(response)) { fail('Bulk rate update', response); return; }
            say('ok', 'Rate updated for all available ' + response.data.roomType + ' rooms on ' + response.data.date + '.');
            el('bulk-rate').value = '';
            loadRooms();
        } finally {
            button.disabled = false;
        }
    }

    function openRoomEditor(day) {
        if (!day || day.status === 'PAST' || day.status === 'STAYED') return;
        state.editingRoom = day;
        el('update-summary').textContent = day.roomNumber + ' · ' + day.roomType + ' · ' + day.date;
        el('update-message').textContent = '';
        el('update-status').value = day.status === 'BLOCKED' ? 'BLOCKED' : 'AVAILABLE';
        el('room-editor').showModal();
    }

    // ---------------------------------------------------------------- 改房态（FR-16 / FR-19）

    function submitUpdate(event) {
        event.preventDefault();
        var update = {
            roomId: state.editingRoom.roomId,
            body: {
                date: state.editingRoom.date,
                status: el('update-status').value,
                confirmed: false
            }
        };
        sendUpdate(update);
    }

    function sendUpdate(update) {
        el('save-room').disabled = true;
        el('conflict-confirm').disabled = true;
        api.request('PATCH', '/api/rooms/' + encodeURIComponent(update.roomId) + '/availability', update.body)
            .then(function (envelope) {
                if (!api.isOk(envelope)) {
                    fail('Availability update', envelope);
                    return;
                }
                var result = envelope.data;
                if (!result.applied) {
                    showConflict(update, result.affectedBookings);
                    return;
                }
                hideConflict();
                el('room-editor').close();
                var text = 'Saved. Availability updated for ' + update.body.date + '.';
                if (result.affectedBookings.length) {
                    text += 'Guests notified: ' + result.notified + '.';
                    if (result.notifyFailed) {
                        text += ' Emails that could not be sent: ' + result.notifyFailed + '. Contact these guests by phone';
                    }
                    text += '. Affected bookings: ' + result.affectedBookings.join(', ') + '.';
                }
                say(result.notifyFailed ? 'warn' : 'ok', text);
                loadRooms();
            }).finally(function () {
                el('save-room').disabled = false;
                el('conflict-confirm').disabled = false;
            });
    }

    function showConflict(update, bookings) {
        state.pendingUpdate = update;
        el('conflict-text').textContent = 'For ' + update.body.date + ', this room has ' + bookings.length
            + ' affected bookings. Availability is unchanged.';
        el('conflict-list').innerHTML = bookings.map(function (no) {
            return '<li>' + escapeHtml(no) + ' · Notification pending confirmation</li>';
        }).join('');
        if (!el('conflict-box').open) el('conflict-box').showModal();
        say('warn', 'Confirmation required. This change affects ' + bookings.length + ' bookings. Confirm or go back.');
        el('conflict-cancel').focus();
    }

    function hideConflict() {
        state.pendingUpdate = null;
        el('conflict-box').close();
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
        say('ok', 'Update cancelled. Availability is unchanged.');
        el('update-status').focus();
    }

    // ---------------------------------------------------------------- 订单（FR-17 / FR-18 / FR-20）

    /** 列表里显示的列：后端给了哪些字段就显示哪些（FR-17 的字段由成员 2 的 C-12 提供). */
    var BOOKING_COLUMNS = [
        ['bookingNo', 'Booking reference'], ['guest', 'Guest'], ['identityNumber', 'ID number'], ['roomType', 'Room type'],
        ['roomCount', 'Rooms'], ['checkIn', 'Check-in'], ['checkOut', 'Check-out'], ['source', 'Source'],
        ['total', 'Total (¥)'], ['status', 'Status'], ['specialRequests', 'Special Requests']
    ];
    var BOOKING_ROW_STYLE = {
        RESERVED: 'booked', CHECKED_IN: 'booked', CHECKED_OUT: 'available', CANCELLED: 'blocked'
    };

    function loadBookings() {
        api.request('GET', '/api/admin/bookings').then(function (envelope) {
            if (el('staff-panel').hidden) return;
            if (!api.isOk(envelope)) {
                fail('Booking list', envelope);
                return;
            }
            state.bookings = envelope.data;
            updateTypeFilter('booking-type-filter', state.bookings);
            renderBookings();
        });
    }

    function renderBookings() {
        var status = el('booking-status-filter').value;
        var type = el('booking-type-filter').value;
        var query = el('booking-search').value.trim().toLowerCase();
        var [key, direction] = el('booking-sort').value.split(':');
        var rows = state.bookings.filter(function (row) {
            return (!status || row.status === status) && (!type || row.roomType === type)
                && [row.bookingNo, row.guest].some(function (value) {
                    return String(value ?? '').toLowerCase().includes(query);
                });
        });
        rows.sort(function (a, b) {
            var order = String(a[key] ?? '').localeCompare(String(b[key] ?? ''), 'en', { numeric: true });
            return direction === 'desc' ? -order : order;
        });
        if (!rows.length) {
            el('booking-list').innerHTML = '<p>No bookings match the filters.</p>';
            return;
        }
        var html = '<table><caption>Bookings (' + rows.length + ')</caption><thead><tr><th scope="col">Action</th>';
        BOOKING_COLUMNS.forEach(function (col) { html += '<th scope="col">' + col[1] + '</th>'; });
        html += '</tr></thead><tbody>';
        rows.forEach(function (row) {
            html += '<tr class="is-' + (BOOKING_ROW_STYLE[row.status] || 'closed') + '">'
                + '<td><button type="button" class="secondary" data-booking="' + escapeHtml(row.bookingNo) + '"'
                + ' aria-label="Manage booking ' + escapeHtml(row.bookingNo) + '">Manage</button></td>';
            BOOKING_COLUMNS.forEach(function (col) {
                var value = row[col[0]];
                html += '<td>' + escapeHtml(col[0] === 'status' ? BOOKING_STATUS_TEXT[value] || value : value) + '</td>';
            });
            html += '</tr>';
        });
        el('booking-list').innerHTML = html + '</tbody></table>';
    }

    function openBookingEditor(reference) {
        el('booking-form').reset();
        el('booking-message').textContent = '';
        el('op-booking').value = reference;
        el('booking-editor').showModal();
        el('op-status').focus();
    }

    function bookingNo() {
        var no = el('op-booking').value.trim();
        if (!no) {
            say('error', 'Enter a booking reference or select a booking from the list.');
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
                    fail('Status update', envelope);
                    return;
                }
                say('ok',  'Booking ' + no + ' updated to ' + BOOKING_STATUS_TEXT[status] + '.');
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
        if (!window.ResortDate.parse(newCheckOut)) {
            say('error', 'Enter a valid new check-out date as YYYY-MM-DD.');
            el('op-checkout').focus();
            return;
        }
        api.request('PATCH', '/api/bookings/' + encodeURIComponent(no) + '/extend', { newCheckOut: newCheckOut })
            .then(function (envelope) {
                if (!api.isOk(envelope)) {
                    fail('Stay extension', envelope);
                    return;
                }
                say('ok',  'Booking ' + no + ' has been extended. New check-out: ' + envelope.data.checkOut + '.');
                loadBookings();
                loadRooms();
            });
    }

    function refund() {
        var no = bookingNo();
        if (!no) {
            return;
        }
        var reason = el('op-refund-reason').value.trim() || 'Staff refund';
        var button = el('op-refund-btn');
        button.disabled = true;
        api.request('POST', '/api/bookings/' + encodeURIComponent(no) + '/refund', { reason: reason })
            .then(function (envelope) {
                if (!api.isOk(envelope)) {
                    fail('Full refund', envelope);
                    return;
                }
                say('ok', 'Refunded booking ' + no + ' in full for ¥' + envelope.data.amount
                    + ' (refund reference ' + envelope.data.refundId + ').');
                el('op-refund-reason').value = '';
            }).finally(function () {
                button.disabled = false;
            });
    }

    // ---------------------------------------------------------------- 启动

    var PAYMENT_STATUS = {
        pending: ['Pending', 'closed'], paid: ['Paid', 'booked'],
        closed: ['Cancelled / expired', 'blocked'],
        partial: ['Partially refunded', 'available'], refunded: ['Refunded', 'blocked']
    };
    var currency = new Intl.NumberFormat('en', { style: 'currency', currency: 'CNY', maximumFractionDigits: 0 });

    function paymentStatus(payment) {
        if (!payment.processed) return payment.closed ? 'closed' : 'pending';
        if (payment.refundedAmount <= 0) return 'paid';
        return payment.refundedAmount >= payment.amount ? 'refunded' : 'partial';
    }

    function loadPayments() {
        var request = api.request('GET', '/api/admin/payments');
        state.paymentRequest = request;
        el('payment-summary').textContent = 'Loading transactions…';
        request.then(function (envelope) {
            if (state.paymentRequest !== request || el('staff-panel').hidden) return;
            if (!api.isOk(envelope)) {
                state.payments = [];
                el('payment-list').replaceChildren();
                el('payment-summary').textContent = 'Payment transactions could not be loaded.';
                fail('Payment transactions', envelope);
                return;
            }
            state.payments = envelope.data;
            renderPayments();
        });
    }

    function renderPayments() {
        var type = el('payment-type').value;
        var status = el('payment-status').value;
        var query = el('payment-search').value.trim().toLowerCase();
        var rows = state.payments.filter(function (payment) {
            return (!type || payment.type === type) && (!status || paymentStatus(payment) === status)
                && [payment.paymentId, payment.bookingNo, payment.payer, payment.gatewayTradeNo].some(function (value) {
                    return String(value ?? '').toLowerCase().includes(query);
                });
        });
        var totals = rows.reduce(function (sum, payment) {
            if (payment.processed) sum.received += payment.amount;
            sum.refunded += payment.refundedAmount;
            return sum;
        }, { received: 0, refunded: 0 });
        el('payment-summary').textContent = rows.length + ' transactions · Received ' + currency.format(totals.received)
            + ' · Refunded ' + currency.format(totals.refunded) + ' · Net ' + currency.format(totals.received - totals.refunded);
        if (!rows.length) {
            el('payment-list').innerHTML = '<p>No transactions match the filters.</p>';
            return;
        }
        var columns = ['Payment ID', 'Type', 'Booking Reference', 'Guest / Member', 'Method',
            'Amount', 'Refunded', 'Status', 'Paid At', 'Gateway Reference'];
        el('payment-list').innerHTML = '<table><caption>Payment Transactions</caption><thead><tr>'
            + columns.map(function (column) { return '<th scope="col">' + column + '</th>'; }).join('')
            + '</tr></thead><tbody>' + rows.map(function (payment) {
                var [label, color] = PAYMENT_STATUS[paymentStatus(payment)];
                var values = [payment.paymentId, payment.type === 'BOOKING' ? 'Booking' : 'Membership',
                    payment.bookingNo, payment.payer, payment.method, currency.format(payment.amount),
                    currency.format(payment.refundedAmount), label,
                    payment.paidAt?.replace('T', ' '), payment.gatewayTradeNo];
                return '<tr class="is-' + color + '">' + values.map(function (value) {
                    return '<td>' + escapeHtml(value ?? '—') + '</td>';
                }).join('') + '</tr>';
            }).join('') + '</tbody></table>';
    }

    function init() {

        el('room-date-field').innerHTML = window.ResortDate.field('range-from', 'Date');
        window.ResortDate.attach(el('range-from'));
        el('booking-date-field').innerHTML = window.ResortDate.field('op-checkout', 'New check-out date');
        el('op-checkout').required = false;
        window.ResortDate.attach(el('op-checkout'));
        el('range-from').value = window.ResortDate.today();
        el('rooms-tab').addEventListener('click', function () { showWorkspace('rooms'); });
        el('bookings-tab').addEventListener('click', function () { showWorkspace('bookings'); });
        el('payments-tab').addEventListener('click', function () { showWorkspace('payments'); });
        el('payment-type').addEventListener('change', renderPayments);
        el('payment-status').addEventListener('change', renderPayments);
        el('payment-search').addEventListener('input', renderPayments);
        el('reload-payments').addEventListener('click', loadPayments);
        el('room-status').addEventListener('change', renderRoomGrid);
        el('room-type').addEventListener('change', renderRoomGrid);
        el('room-grid').addEventListener('click', function (event) {
            var button = event.target.closest('button[data-room]');
            if (button) openRoomEditor(state.days.find(function (day) { return String(day.roomId) === button.dataset.room; }));
        });
        ['booking-status-filter', 'booking-type-filter', 'booking-sort'].forEach(function (id) {
            el(id).addEventListener('change', renderBookings);
        });
        el('booking-search').addEventListener('input', renderBookings);
        el('booking-list').addEventListener('click', function (event) {
            var button = event.target.closest('button[data-booking]');
            if (button) openBookingEditor(button.dataset.booking);
        });
        el('close-room-editor').addEventListener('click', function () { el('room-editor').close(); });
        el('close-booking-editor').addEventListener('click', function () { el('booking-editor').close(); });

        el('login-form').addEventListener('submit', login);
        el('logout-btn').addEventListener('click', logout);
        el('range-form').addEventListener('submit', loadRooms);
        el('update-form').addEventListener('submit', submitUpdate);
        el('bulk-rate-form').addEventListener('submit', updateBulkRate);
        el('conflict-confirm').addEventListener('click', confirmConflict);
        el('conflict-box').addEventListener('cancel', function (event) {
            event.preventDefault();
            cancelConflict();
        });
        el('conflict-cancel').addEventListener('click', cancelConflict);
        el('reload-bookings').addEventListener('click', loadBookings);
        el('op-status-btn').addEventListener('click', updateStatus);
        el('op-extend-btn').addEventListener('click', extendStay);
        el('op-refund-btn').addEventListener('click', refund);
        el('booking-form').addEventListener('submit', function (event) { event.preventDefault(); });

        // 已经登录过（session 还在）就直接进管理面板，否则显示登录表单
        api.request('GET', '/api/staff/session').then(function (envelope) {
            if (api.isOk(envelope)) {
                showPanel(envelope.data.staffName);
            } else {
                showLogin();
            }
        });
    }

    document.addEventListener('DOMContentLoaded', init);
})();
