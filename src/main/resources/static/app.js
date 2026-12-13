/*
 * Customer 页面入口（开发阶段 B-6 冻结，阶段 D 填交互）。
 *
 * 冻结的是「页面怎么启动、路由怎么切、Status放在哪、错误怎么显示」这四件事；
 * 阶段 D 在 TODO(D) 处补：搜房表单与结果列表、下单、支付、查单 / 取消，
 * 以及两个定时器——房态 2.5 秒轮询、15 分钟支付倒计时。（延住属 Staff 流程，见 admin.js 与 DS-UI-02）
 *
 * 约定（不许破坏）：
 *   - 所有后端调用只在 ResortApi（api.js）里做，本文件不出现 fetch。
 *   - 页面Status集中在 state；渲染函数都是 render*，只读 state。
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

    /** 页面Status：阶段 D 的倒计时、轮询句柄都挂在这里。 */
    var state = {
        route: 'home',
        queries: null,          // 上一次搜房条件
        rooms: [],              // 搜房结果
        lastBooking: null,      // 最近一次下单返回 { bookingNo, status, total }
        payment: null,          // 最近一次支付返回 { paymentId, processed, amount }
        timer: null,            // 15 分钟支付倒计时句柄（阶段 D）
        poller: null,           // 2.5s 房态刷新句柄（阶段 D）
        deadline: null,         // 倒计时截止时间戳（毫秒）
        cart: new Map(),
        quote: null,
        quoteRequest: null,
        availabilityRequest: null,
        bookingNo: null,        // 查单用的Booking reference
        identityNumber: null    // 查单 / 取消用的ID number
    };

    /** 路由表：hash -> 渲染函数。 */
    var routes = {
        'home': renderHome,
        'search': renderSearch,
        'booking': renderBooking,
        'checkout': renderCheckout,
        'myOrder': renderMyOrder,
        'member': renderMember,
        'guestProfiles': renderGuestProfiles
    };

    function navigate(route) {
        if (!Object.hasOwn(routes, route)) {
            route = 'home';
        }
        var details = el('room-details');
        if (details && details.open) details.close();
        state.route = route;
        stopTimers();
        routes[route]();
        document.querySelectorAll('.site-header a[href^="#/"]').forEach(function (link) {
            if (link.hash === '#/' + route) {
                link.setAttribute('aria-current', 'page');
            } else {
                link.removeAttribute('aria-current');
            }
        });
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

    function renderHome() {
        var roomTypes = [
            { name: 'Standard', capacity: 2, illustration: 'M38 75V41h103v34M31 109V75h117v34M31 97h117M52 75V60h33v15M94 75V60h33v15' },
            { name: 'Deluxe', capacity: 2, illustration: 'M25 112h130M35 91V43h110v48M90 43v48M35 66h110M45 86l20-14 13 9 24-22 32 27' },
            { name: 'Suite', capacity: 4, illustration: 'M24 111h132M38 96V62h12v21h80V62h12v34H38ZM50 83V53h80v30M90 53v30M48 96v15m84-15v15' }
        ];
        var roomCards = roomTypes.map(function (room) {
            return '<li class="room-card"><svg viewBox="0 0 180 140" aria-hidden="true">'
                + '<path d="' + room.illustration + '"/></svg>'
                + '<div><h3>' + roomDetailsButton(room.name) + '</h3><p>Up to ' + room.capacity + ' guests</p></div></li>';
        }).join('');
        root().innerHTML = ''
            + '<section class="home-hero" aria-labelledby="home-title">'
            + '  <div>'
            + '    <h1 id="home-title">Book Your Stay</h1>'
            + '    <p>Choose your dates to see available rooms and rates.</p>'
            + '    <div class="home-actions">'
            + '      <a class="button" href="#/search">Find Rooms</a>'
            + '      <a href="#/myOrder">Look Up a Booking</a>'
            + '    </div>'
            + '  </div>'
            + '  <img src="/resort-lines.svg" alt="" width="540" height="230">'
            + '</section>'
            + '<section class="home-rooms" aria-labelledby="home-rooms-title">'
            + '<h2 id="home-rooms-title">Room Types</h2>'
            + '<ul class="room-cards" role="list">' + roomCards + '</ul>'
            + '<a href="#/search">Check availability and rates</a>'
            + '</section>';
    }

    function roomDetailsButton(roomType) {
        return '<button type="button" class="room-details-link" aria-haspopup="dialog" data-room-details="'
            + escapeHtml(roomType) + '">' + escapeHtml(roomType) + '</button>';
    }

    async function openRoomDetails(roomType) {
        var dialog = el('room-details');
        var title = el('room-details-title');
        var status = el('room-details-status');
        var content = el('room-details-content');
        var request = api.getRoomType(roomType);
        dialog.roomRequest = request;
        title.textContent = roomType;
        content.replaceChildren();
        status.textContent = 'Loading room details…';
        dialog.showModal();

        var response = await request;
        if (!dialog.open || dialog.roomRequest !== request) return;
        if (!api.isOk(response)) {
            status.textContent = response.error && response.error.code === 'NOT_FOUND'
                ? 'Details for this room type are currently unavailable.'
                : 'Could not load room details. Close this window and try again.';
            return;
        }
        status.textContent = '';
        renderRoomDetails(content, response.data);
    }

    function renderRoomDetails(content, room) {
        var floors = room.floorFrom === room.floorTo ? room.floorFrom : room.floorFrom + '–' + room.floorTo;
        var facts = [
            ['Floor', floors], ['Room size', room.areaSqm + ' m²'],
            ['Beds', room.bedCount + ' · ' + room.bedType], ['Maximum guests', room.capacity]
        ];
        var gallery = document.createElement('div');
        gallery.className = 'room-gallery';
        room.images.forEach(function (image) {
            var photo = document.createElement('img');
            photo.src = image.url;
            photo.alt = image.alt;
            gallery.append(photo);
        });
        content.innerHTML = '<dl class="room-facts">' + facts.map(function (fact) {
            return '<div><dt>' + fact[0] + '</dt><dd>' + escapeHtml(fact[1]) + '</dd></div>';
        }).join('') + '</dl><h3>Room Amenities</h3><ul class="room-amenities">' + room.amenities.map(function (amenity) {
            var state = amenity.available ? 'Available' : 'Not available';
            return '<li><span>' + escapeHtml(amenity.name) + '</span><strong>' + state + '</strong></li>';
        }).join('') + '</ul>';
        if (gallery.childElementCount) content.prepend(gallery);
    }

    function renderGuestProfiles() {
        root().innerHTML = '<div id="saved-guest-page"></div>';
        window.ResortGuestProfiles.renderPage(el('saved-guest-page'), function () { signInFor('guestProfiles'); });
    }

    function renderMember() {
        root().innerHTML = '<div id="member-centre"></div>';
        window.ResortMember.renderMemberCentre(el('member-centre'), function () {
            var target = state.returnAfterLogin;
            state.returnAfterLogin = null;
            state.signedIn = false;
            state.lastBooking = null;
            state.selectedOrder = null;
            state.bookingNo = null;
            if (!target) return false;
            location.hash = '#/' + target;
            return true;
        });
    }

    function renderSearch() {
        root().innerHTML = '<section class="search-intro"><h1>Find Rooms</h1><p>Choose your stay dates, then select rooms.</p></section>'
            + '<section class="panel" aria-label="Room search"><form id="search-form" class="customer-fields">'
            + window.ResortDate.field('checkIn', 'Check-in')
            + window.ResortDate.field('checkOut', 'Check-out')
            + '<button type="submit">Search</button></form>'
            + '<p id="search-msg" role="status"></p>'
            + '<div id="room-list" class="table-wrap" tabindex="0" role="region" aria-label="Available Room Types"></div>'
            + '<div id="cart-summary" class="booking-summary" hidden><div><strong id="cart-total"></strong>'
            + '<div id="cart-status" role="status"></div></div>'
            + '<button id="confirm-cart" type="button" disabled>Confirm Booking</button></div></section>';
        window.ResortDate.attach(el('checkIn'), window.ResortDate.today);
        window.ResortDate.attach(el('checkOut'), function () {
            var checkIn = window.ResortDate.parse(value('checkIn'));
            if (!checkIn || value('checkIn') < window.ResortDate.today()) return window.ResortDate.today();
            checkIn.setUTCDate(checkIn.getUTCDate() + 1);
            return checkIn.toISOString().slice(0, 10);
        });
        el('search-form').onsubmit = doSearch;
        el('checkIn').addEventListener('input', function () { el('checkOut').setCustomValidity(''); });
        el('room-list').onclick = changeQuantity;
        el('confirm-cart').onclick = async function () {
            var button = el('confirm-cart');
            var account = await window.ResortMember.session();
            if (el('confirm-cart') !== button || button.disabled) return;
            if (!account) signInFor('checkout');
            else location.hash = '#/checkout';
        };
        if (state.queries) {
            el('checkIn').value = state.queries.checkIn;
            el('checkOut').value = state.queries.checkOut;
            renderRoomList();
            updateCartSummary();
            refreshQuote();
            startPoller();
        }
    }

    function renderCheckout() {
        if (!state.queries || !state.cart.size) {
            root().innerHTML = '<h1>Review Your Booking</h1><div class="panel"><p>Select rooms to continue.</p>'
                + '<a class="button" href="#/search">Find Rooms</a></div>';
            return;
        }
        root().innerHTML = '<h1>Review Your Booking</h1><section class="panel">'
            + '<h2>Booking Summary</h2><p>' + escapeHtml(state.queries.checkIn + ' to ' + state.queries.checkOut) + '</p>'
            + '<div id="checkout-summary"></div><p id="checkout-quote-status" role="status"></p>'
            + '<a href="#/search">Back to room selection</a></section>'
            + '<section class="panel" id="guest-details">'
            + '  <h2>Guest Details</h2>'
            + '<div id="booking-profiles" class="member-actions">'
            + '<div><label for="booking-guest-profile">Guest profile</label>'
            + '<select id="booking-guest-profile"><option value="">Enter guest details manually</option></select></div>'
            + '<button type="button" class="secondary">New Guest Profile</button><span role="status"></span></div>'
            + '  <form id="booking-form" class="customer-fields">'
            + '    <label>Full name <input id="g-name" required></label>'
            + '    <label>ID number <input id="g-identity" required></label>'
            + '    <label>Phone <input id="g-phone" required></label>'
            + '    <label>Email <input id="g-email" type="email" required></label>'
            + '    <label>Special requests <input id="g-requests"></label>'
            + '    <div class="checkout-actions"><button type="submit" id="checkout-pay" disabled>Pay</button></div>'
            + '  </form>'
            + '  <p id="booking-msg" role="status"></p>'
            + '</section><dialog id="new-guest-profile" class="panel" aria-labelledby="new-guest-title">'
            + '<div class="room-details-header"><h2 id="new-guest-title">New Guest Profile</h2>'
            + '<form method="dialog"><button class="secondary">Close</button></form></div>'
            + '<div data-profile-editor></div></dialog>';

        var form = el('booking-form');
        form.onsubmit = doCreateBooking;
        window.ResortMember.session().then(function (account) {
            if (el('booking-form') !== form) return;
            if (!account) { signInFor('checkout'); return; }
            window.ResortGuestProfiles.attachToBooking(el('booking-profiles'), form, el('new-guest-profile'));
            refreshQuote();
        });
    }

    function renderBooking() {
        var b = state.lastBooking;
        if (!b || b.paid === true) {
            root().innerHTML = '<section><h1>Pending Payment</h1><div class="panel"><p>You have no bookings awaiting payment.</p><a class="button" href="#/search">Find Rooms</a></div></section>';
            return;
        }
        root().innerHTML = ''
            + '<section class="payment-page">'
            + '  <h1>Alipay Payment</h1><div class="panel">'
            + '  <p>Amount due <strong class="amount">¥' + escapeHtml(b.total) + '</strong></p>'
            + '  <dl class="details"><div><dt>Booking reference</dt><dd>' + escapeHtml(b.bookingNo) + '</dd></div>'
            + '  <div><dt>Status</dt><dd>' + escapeHtml(state.deadline > Date.now() ? 'Awaiting payment' : 'Payment expired') + '</dd></div></dl>'
            + '  <p id="countdown"></p>'
            + '  <button id="pay-btn" type="button">Pay with Alipay</button>'
            + '  <p id="pay-msg" role="status"></p><div id="pay-link"></div></div>'
            + '</section>';

        el('pay-btn').addEventListener('click', doPay);
        startCountdown();
    }

    function signInFor(route) {
        window.ResortMember.clearSession();
        state.returnAfterLogin = route;
        location.hash = '#/member';
    }

    function renderMyOrder() {
        root().innerHTML = '<section><h1>My Bookings</h1><p id="order-msg" role="status">Loading bookings…</p>'
            + '<div id="order-matches"></div></section>'
            + '<dialog id="booking-details-dialog" class="panel" aria-labelledby="booking-details-title">'
            + '<div class="room-details-header"><h2 id="booking-details-title">Booking Details</h2>'
            + '<form method="dialog"><button class="secondary" autofocus>Close</button></form></div>'
            + '<div id="order-detail"></div>'
            + '<section id="order-actions" hidden>'
            + '<button id="order-pay" type="button" hidden>Continue to Payment</button> '
            + '<button id="cancel-btn" class="danger" type="button" hidden>Cancel Booking</button></section>'
            + '<p id="action-msg" role="status"></p></dialog>';
        el('cancel-btn').onclick = doCancel;
        el('order-pay').onclick = function () {
            var order = state.selectedOrder;
            if (!canContinuePayment(order)) {
                renderOrderDetail(order);
                el('action-msg').textContent = 'This booking is no longer awaiting payment.';
                return;
            }
            state.lastBooking = order;
            state.deadline = order.deadline;
            el('booking-details-dialog').close();
            location.hash = '#/booking';
        };
        doQuery();
    }

    /* ---- 搜房与房态 2.5 秒轮询 ---- */

    function doSearch(event) {
        event.preventDefault();
        var checkIn = value('checkIn');
        var checkOut = value('checkOut');
        for (var id of ['checkIn', 'checkOut']) {
            if (!window.ResortDate.parse(el(id).value)) {
                el(id).setCustomValidity('Enter a valid date as YYYY-MM-DD.');
                el(id).reportValidity();
                return;
            }
        }
        if (checkIn < window.ResortDate.today() || checkOut <= checkIn) {
            var invalid = el(checkIn < window.ResortDate.today() ? 'checkIn' : 'checkOut');
            invalid.setCustomValidity(checkIn < window.ResortDate.today()
                ? 'Check-in cannot be in the past.' : 'Check-out must be after check-in.');
            invalid.reportValidity();
            return;
        }
        stopTimers();
        state.queries = { checkIn: checkIn, checkOut: checkOut };
        state.rooms = [];
        state.cart.clear();
        state.quote = null;
        state.quoteRequest = null;
        renderRoomList();
        updateCartSummary();
        el('search-msg').textContent = 'Searching…';
        loadAvailability().then(function (loaded) {
            if (loaded && state.route === 'search') startPoller();
        });
    }

    async function loadAvailability(quiet) {
        var query = state.queries;
        var request = api.searchRooms(query.checkIn, query.checkOut, 1);
        state.availabilityRequest = request;
        var response = await request;
        if (state.route !== 'search' || state.queries !== query || state.availabilityRequest !== request) return false;
        if (!api.isOk(response)) {
            if (!quiet) el('search-msg').textContent = api.errorText(response);
            return false;
        }
        var rooms = response.data || [];
        el('search-msg').textContent = rooms.length ? '' : 'No rooms are available for these dates.';
        if (quiet && JSON.stringify(rooms) === JSON.stringify(state.rooms)) return true;
        state.rooms = rooms;
        var changed = false;
        state.cart.forEach(function (count, type) {
            var room = rooms.find(function (offer) { return offer.roomType === type; });
            var available = room ? room.available : 0;
            if (count > available) {
                changed = true;
                if (available) state.cart.set(type, available);
                else state.cart.delete(type);
            }
        });
        if (!el('room-details').open) renderRoomList();
        if (state.cart.size || changed) refreshQuote(changed ? 'Selection adjusted to match current availability.' : '');
        else updateCartSummary();
        return true;
    }

    var roomPriceFormat = new Intl.NumberFormat('en', { maximumFractionDigits: 2 });

    function money(amount) { return '¥' + roomPriceFormat.format(amount); }

    function quantityButtons(room) {
        var count = state.cart.get(room.roomType) || 0;
        var type = escapeHtml(room.roomType);
        var add = '<button type="button" data-quantity="1" data-type="' + type + '" aria-label="Add ' + type
            + ' room"' + (count >= room.available ? ' disabled' : '') + '>+</button>';
        if (!count) return add;
        return '<button type="button" class="secondary" data-quantity="-1" data-type="' + type + '" aria-label="Remove '
            + type + ' room">−</button><span aria-live="polite">' + count + '</span>' + add;
    }

    function renderRoomList() {
        var list = el('room-list');
        var focused = document.activeElement;
        var action = focused?.dataset?.quantity;
        var type = focused?.dataset?.type;
        list.innerHTML = state.rooms.length ? '<table><caption>Available Room Types · average per room / night</caption>'
            + '<thead><tr><th>Room type</th><th>Standard rate</th><th>Member rate</th><th>Rooms available</th><th>Action</th></tr></thead><tbody>'
            + state.rooms.map(function (room) {
                return '<tr><td>' + roomDetailsButton(room.roomType) + '</td><td>' + money(room.price / room.nights)
                    + '</td><td>' + money(room.memberPrice / room.nights) + '</td><td>' + room.available
                    + '</td><td><div class="room-quantity">' + quantityButtons(room) + '</div></td></tr>';
            }).join('') + '</tbody></table>' : '';
        if (action) {
            var buttons = Array.from(list.querySelectorAll('button[data-quantity]:enabled'));
            (buttons.find(function (button) { return button.dataset.type === type && button.dataset.quantity === action; })
                || buttons.find(function (button) { return button.dataset.type === type; }))?.focus();
        }
    }

    function changeQuantity(event) {
        var button = event.target.closest('button[data-quantity]');
        if (!button) return;
        var type = button.dataset.type;
        var room = state.rooms.find(function (offer) { return offer.roomType === type; });
        if (!room) return;
        var count = (state.cart.get(type) || 0) + Number(button.dataset.quantity);
        if (count < 0 || count > room.available) return;
        if (count) state.cart.set(type, count);
        else state.cart.delete(type);
        renderRoomList();
        refreshQuote();
    }

    function updateCartSummary(message) {
        var summary = el('cart-summary');
        if (summary) {
            summary.hidden = !state.rooms.length;
            el('confirm-cart').disabled = !state.quote;
            el('cart-total').textContent = 'Total ' + (state.quote ? money(state.quote.total) : state.cart.size ? '—' : '¥0');
            el('cart-status').textContent = message || (state.quote?.memberRate ? 'Member rate applied' : '');
        }
        var checkout = el('checkout-summary');
        if (checkout) {
            el('checkout-pay').disabled = !state.quote;
            el('checkout-quote-status').textContent = message || '';
            checkout.innerHTML = state.quote ? '<dl class="details">' + state.quote.roomLines.map(function (line) {
                return '<div><dt>' + escapeHtml(line.roomType) + ' × ' + line.roomCount + '</dt><dd>' + money(line.total) + '</dd></div>';
            }).join('') + '<div><dt>Total' + (state.quote.memberRate ? ' (member rate)' : '') + '</dt><dd>'
                + money(state.quote.total) + '</dd></div></dl>' : '';
        }
    }

    function selectedRooms() {
        return Array.from(state.cart, function (entry) { return { roomType: entry[0], roomCount: entry[1] }; });
    }

    async function refreshQuote(notice) {
        state.quote = null;
        state.quoteRequest = null;
        if (!state.cart.size) { updateCartSummary(notice); return; }
        updateCartSummary('Calculating total…');
        var request = api.request('POST', '/api/bookings/quote', Object.assign({ selections: selectedRooms() }, state.queries));
        state.quoteRequest = request;
        var response = await request;
        if (state.quoteRequest !== request) return;
        if (api.isOk(response)) state.quote = response.data;
        updateCartSummary(api.isOk(response) ? notice : api.errorText(response));
    }

    function startPoller() {
        if (state.poller) clearInterval(state.poller);
        state.poller = setInterval(function () {
            if (!el('room-details').open) loadAvailability(true);
        }, POLL_INTERVAL_MS);
    }

    async function doCreateBooking(event) {
        event.preventDefault();
        var quote = state.quote;
        if (!quote || !state.cart.size) return;
        var button = el('checkout-pay');
        if (button.disabled) return;
        button.disabled = true;
        var payload = Object.assign({
            name: value('g-name'), identityNumber: value('g-identity'), phone: value('g-phone'),
            email: value('g-email'), specialRequests: value('g-requests'),
            selections: selectedRooms(), expectedTotal: quote.total
        }, state.queries);
        var response = await api.createBooking(payload);
        if (el('checkout-pay') !== button) return;
        if (!api.isOk(response)) {
            if (response.error?.code === 'NOT_LOGGED_IN') { signInFor('checkout'); return; }
            el('booking-msg').textContent = api.errorText(response);
            if (response.error?.code === 'QUOTE_CHANGED') refreshQuote('Review the updated total before paying.');
            else if (response.error?.code !== 'ROOM_UNAVAILABLE') button.disabled = false;
            return;
        }
        state.lastBooking = response.data;
        state.deadline = Date.now() + PAYMENT_WINDOW_MS;
        state.cart.clear();
        state.quote = null;
        location.hash = '#/booking';
    }

    function finishPayment(booking) {
        stopTimers();
        state.lastBooking = null;
        window.alert('Payment received for booking ' + booking.bookingNo + '.');
        location.hash = '#/myOrder';
    }

    function showAlipayLink(url) {
        if (!url) return;
        var paymentUrl;
        try { paymentUrl = new URL(url); } catch (error) { return; }
        // 只允许跳转到支付宝域名，避免被后端返回的任意链接钓鱼。
        // 沙箱网关是 openapi-sandbox.dl.alipaydev.com，与生产的 alipay.com 不是同一个域，
        // 早期白名单只写 alipay.com，导致沙箱下付款链接被静默丢弃（点了没反应）。
        var host = paymentUrl.hostname;
        var alipayHost = host === 'alipay.com' || host.endsWith('.alipay.com')
                || host === 'alipaydev.com' || host.endsWith('.alipaydev.com');
        if (paymentUrl.protocol !== 'https:' || !alipayHost) return;
        var link = document.createElement('a');
        link.className = 'button';
        link.href = paymentUrl.href;
        link.target = '_blank';
        link.rel = 'noopener noreferrer';
        link.textContent = 'Open Alipay';
        el('pay-link').replaceChildren(link);
    }

    async function doPay() {
        var booking = state.lastBooking;
        var button = el('pay-btn');
        if (!booking || button.disabled || state.deadline <= Date.now()) return;
        button.disabled = true;
        var envelope = await api.payBooking(booking.bookingNo, booking.total);
        if (el('pay-btn') !== button) return;
        if (!api.isOk(envelope)) {
            passThroughError(el('pay-msg'), envelope, 'Payment failed', 'Try again later or review the booking in My Bookings.');
            if (state.deadline > Date.now()) button.disabled = false;
            return;
        }
        if (envelope.data.processed === true) { finishPayment(booking); return; }
        el('pay-msg').textContent = 'Waiting for Alipay to confirm your payment.';
        showAlipayLink(envelope.data.paymentUrl);
        state.poller = setInterval(async function () {
            if (state.deadline <= Date.now()) { clearInterval(state.poller); state.poller = null; return; }
            var response = await api.queryPayment(envelope.data.paymentId);
            if (el('pay-btn') === button && api.isOk(response) && response.data.processed === true) finishPayment(booking);
        }, 3000);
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
            el('pay-btn').disabled = true;
            node.textContent = 'The payment window has expired. Unpaid bookings are cancelled automatically.';
            return;
        }
        var totalSeconds = Math.ceil(remain / 1000);
        var minutes = String(Math.floor(totalSeconds / 60)).padStart(2, '0');
        var seconds = String(totalSeconds % 60).padStart(2, '0');
        node.textContent = 'Time left to pay: ' + minutes + ':' + seconds + '. Unpaid bookings are cancelled automatically.';
    }

    /* ---- 查单 / 取消 ---- */

    async function doQuery() {
        var message = el('order-msg');
        var response = await api.listMyBookings();
        if (el('order-msg') !== message) return;
        if (!api.isOk(response)) {
            if (response.error?.code === 'NOT_LOGGED_IN') {
                root().innerHTML = '<div class="account-auth"><section class="panel account-auth-card order-signin"'
                    + ' aria-labelledby="order-signin-title"><h1 id="order-signin-title">My Bookings</h1>'
                    + '<p>Sign in to see your bookings.</p><button type="button" id="order-signin-btn">Sign In</button></section></div>';
                el('order-signin-btn').onclick = function () { signInFor('myOrder'); };
            } else {
                message.textContent = api.errorText(response);
            }
            return;
        }
        var orders = response.data;
        message.textContent = orders.length ? '' : 'You have no bookings yet.';
        if (!orders.length) return;
        orders.forEach(function (order) { order.deadline = Date.now() + order.secondsRemaining * 1000; });
        var matches = el('order-matches');
        matches.className = 'table-wrap';
        matches.innerHTML = '<table><caption>Your bookings</caption><thead><tr>'
            + '<th scope="col">Booking reference</th><th scope="col">Room type</th>'
            + '<th scope="col">Stay dates</th><th scope="col">Status</th><th scope="col">Total</th>'
            + '</tr></thead><tbody></tbody></table>';
        var body = matches.querySelector('tbody');
        orders.forEach(function (order) {
            var row = body.insertRow();
            var reference = document.createElement('button');
            reference.type = 'button';
            reference.className = 'secondary';
            reference.textContent = order.bookingNo;
            reference.setAttribute('aria-haspopup', 'dialog');
            reference.onclick = function () {
                el('action-msg').textContent = '';
                renderOrderDetail(order);
                el('booking-details-dialog').showModal();
            };
            row.insertCell().append(reference);
            [roomDescription(order), order.checkIn + ' to ' + order.checkOut, accountOrderStatus(order), '¥' + order.total]
                .forEach(function (text) { row.insertCell().textContent = text; });
            order.listStatus = row.cells[3];
        });
    }

    function bookingStatus(status) {
        var labels = { RESERVED: 'Reserved', CHECKED_IN: 'Checked in', CHECKED_OUT: 'Checked out', CANCELLED: 'Cancelled' };
        return Object.hasOwn(labels, status) ? labels[status] : status;
    }

    function canContinuePayment(order) {
        return order.status === 'RESERVED' && order.paid === false && order.deadline > Date.now();
    }

    function accountOrderStatus(order) {
        if (order.status === 'RESERVED' && order.paid === false) {
            return canContinuePayment(order) ? 'Awaiting payment' : 'Payment expired';
        }
        return bookingStatus(order.status);
    }

    function roomDescription(order) {
        return order.roomLines?.map(function (line) { return line.roomType + ' × ' + line.roomCount; }).join(', ') || order.roomType;
    }

    function renderOrderDetail(order) {
        state.selectedOrder = order;
        state.bookingNo = order.bookingNo;
        order.listStatus.textContent = accountOrderStatus(order);
        var fields = [
            ['Booking reference', order.bookingNo],
            ['Rooms', roomDescription(order)],
            ['Status', accountOrderStatus(order)],
            ['Booking total', '¥' + order.total],
            ['Payment status', order.paid === true ? 'Paid' : order.paid === false ? 'Unpaid' : 'Unavailable'],
            ['Stay dates', order.checkIn + ' to ' + order.checkOut]
        ];
        el('order-detail').innerHTML = '<dl class="details">' + fields.map(function (field) {
            var status = field[0] === 'Status' ? ' data-order-status' : '';
            return '<div><dt>' + field[0] + '</dt><dd' + status + '>' + escapeHtml(field[1]) + '</dd></div>';
        }).join('') + '</dl>';
        el('order-actions').hidden = order.status !== 'RESERVED';
        el('cancel-btn').hidden = order.status !== 'RESERVED';
        el('order-pay').hidden = !canContinuePayment(order);
    }

    function doCancel() {
        if (!state.bookingNo) {
            passThroughError(el('action-msg'), null, 'Look up your booking first', 'Use the lookup form above before cancelling.');
            return;
        }
        var order = state.selectedOrder;
        var button = el('cancel-btn');
        button.disabled = true;
        api.cancelBooking(order.bookingNo).then(function (envelope) {
            if (api.isOk(envelope)) {
                order.status = 'CANCELLED';
                order.listStatus.textContent = accountOrderStatus(order);
            }
            if (el('cancel-btn') !== button || state.selectedOrder !== order) return;
            if (!api.isOk(envelope)) {
                passThroughError(el('action-msg'), envelope, 'Cancellation failed', 'Only reserved bookings can be cancelled online.');
                return;
            }
            el('order-actions').hidden = true;
            el('order-detail').querySelector('[data-order-status]').textContent = 'Cancelled';
            el('action-msg').textContent =  'Booking ' + order.bookingNo + ' was cancelled. The rooms are available again.';
        }).finally(function () { button.disabled = false; });
    }

    /* ---- 统一错误提示 ---- */

    /**
     * 错误文案三要素（开发指南阶段 D）：发生了什么 + Action是否生效 + 下一步。
     * 后端可能把「发生了什么」写进 error.message，这里只在它之外补足「是否生效 + 下一步」两句，
     * 不去改写后端给的原文。
     */
    function passThroughError(container, envelope, fallback, next) {
        var what = api.errorText(envelope, fallback);
        var text = what + '. No changes were made. ' + (next || 'Please try again later.');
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
        root().addEventListener('click', function (event) {
            var trigger = event.target.closest('[data-room-details]');
            if (trigger) openRoomDetails(trigger.dataset.roomDetails);
        });
        window.addEventListener('hashchange', function () {
            if (location.hash !== '#app') {
                navigate(location.hash.replace('#/', '') || 'home');
                root().focus();
            }
        });
        navigate(location.hash.replace('#/', '') || 'home');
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
