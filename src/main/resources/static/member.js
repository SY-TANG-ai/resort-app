/* A single sign-in and membership centre for all guest accounts. */
window.ResortMember = (function () {
    'use strict';

    var api = window.ResortApi;
    var current = null;
    var loaded = false;

    function session() {
        if (loaded) return Promise.resolve(current);
        return api.request('GET', '/api/account').then(function (response) {
            current = api.isOk(response) ? response.data : null;
            loaded = api.isOk(response) || response.error?.code === 'NOT_LOGGED_IN';
            return current;
        });
    }

    var forms = {
        login: ['Sign In', '/login', ['email', 'password']],
        register: ['Create Account', '/register', ['email', 'password']],
        verify: ['Verify Email', '/verify', ['email', 'code']],
        request: ['Send Reset Code', '/reset-request', ['email']],
        reset: ['Reset Password', '/reset', ['email', 'code', 'password']]
    };
    var fields = {
        email: '<label>Email <input name="email" type="email" autocomplete="username" maxlength="120" required></label>',
        code: '<label>Email code <input name="code" autocomplete="one-time-code" inputmode="numeric" pattern="[0-9]{6}" maxlength="6" title="Enter the 6-digit code from the email" required></label>'
    };

    function renderGuest(host, onLogin, mode, email, notice) {
        var [label, path, names] = forms[mode];
        var password = mode === 'login'
            ? '<label>Password <input name="password" type="password" autocomplete="current-password" required></label>'
            : '<label>New password <input name="password" type="password" minlength="8" maxlength="72" autocomplete="new-password" required></label>';
        host.innerHTML = '<div class="account-auth"><section class="panel account-auth-card" aria-labelledby="account-auth-title">'
            + '<h1 id="account-auth-title">' + label + '</h1>'
            + '<p role="status"></p><form class="customer-fields">'
            + names.map(function (name) { return name === 'password' ? password : fields[name]; }).join('')
            + '<button type="submit">' + label + '</button></form>'
            + '<nav class="account-auth-links" aria-label="Account actions"></nav></section></div>';
        var message = host.querySelector('[role="status"]');
        message.textContent = notice || '';
        var form = host.querySelector('form');
        form.elements.email.value = email || '';
        if (mode === 'reset') {
            form.elements.email.readOnly = true;
            form.elements.code.focus();
        }
        var nav = host.querySelector('nav');
        [['login', 'Sign in'], ['register', 'Register'], ['verify', 'Verify email'],
            ['request', 'Forgot password?']].forEach(function (option) {
            if (mode === option[0]) return;
            var button = document.createElement('button');
            button.type = 'button';
            button.className = 'account-text-link';
            button.textContent = option[1];
            button.onclick = function () { renderGuest(host, onLogin, option[0], form.elements.email.value); };
            nav.append(button);
        });
        form.onsubmit = async function (event) {
            event.preventDefault();
            var controls = host.querySelectorAll('button');
            controls.forEach(function (button) { button.disabled = true; });
            var payload = Object.fromEntries(new FormData(form));
            message.textContent = 'Processing…';
            try {
                var result = await api.request('POST', '/api/account' + path, payload);
                if (!api.isOk(result)) {
                    message.textContent = api.errorText(result);
                    return;
                }
                if (mode === 'login') {
                    loaded = true;
                    current = result.data;
                    if (onLogin()) return;
                    renderMember(host, onLogin);
                } else {
                    var next = {
                        register: ['verify', 'Enter the code sent to your email to complete registration.'],
                        verify: ['login', 'Email verified. You can now sign in.'],
                        request: ['reset', 'If an account exists for this email, a reset code has been sent.'],
                        reset: ['login', 'Password updated. Sign in with your new password.']
                    }[mode];
                    renderGuest(host, onLogin, next[0], payload.email, next[1]);
                }
            } finally {
                controls.forEach(function (button) { button.disabled = false; });
            }
        };
    }

    function renderMember(host, onLogin, selectedPlan, notice) {
        host.innerHTML = '<h1>Account and Membership</h1><section class="panel">'
            + '<p id="account-email"></p><button type="button" class="secondary" data-signout>Sign Out</button></section>'
            + '<section class="panel"><h2>Membership Plans</h2><p id="account-membership"></p>'
            + '<p>Active members receive 10% off room bookings.</p><label for="member-plan">Plan</label>'
            + '<div class="member-actions"><select id="member-plan"><option value="MONTH">Monthly (30 days, ¥10)</option>'
            + '<option value="YEAR">Annual (365 days, ¥100)</option></select>'
            + '<button type="button" data-membership></button></div><p role="status"></p></section>';
        host.querySelector('#account-email').textContent = current.email;
        var signOut = host.querySelector('[data-signout]');
        var action = host.querySelector('[data-membership]');
        var message = host.querySelector('[role="status"]');
        function update() {
            host.querySelector('#account-membership').textContent = current.active
                ? 'Active membership. Expires ' + current.expiryDate + '.'
                : 'No active membership.';
            action.textContent = current.active ? 'Renew' : 'Purchase';
        }
        update();
        if (selectedPlan) host.querySelector('select').value = selectedPlan;
        if (notice) message.textContent = notice;
        signOut.onclick = async function () {
            var result = await api.request('POST', '/api/account/logout');
            if (!api.isOk(result)) { message.textContent = api.errorText(result); return; }
            current = null;
            onLogin();
            renderGuest(host, onLogin, 'login', '', 'Signed out.');
        };
        action.onclick = function () {
            renderMembershipPayment(host, onLogin, host.querySelector('select').value, current.active);
        };
    }

    function renderMembershipPayment(host, onLogin, plan, renewing) {
        var monthly = plan === 'MONTH';
        var amount = monthly ? 10 : 100;
        host.innerHTML = '<section class="payment-page"><h1>Membership Payment</h1>'
            + '<div class="panel"><p>Amount due <strong class="amount">¥' + amount + '</strong></p>'
            + '<dl class="details"><div><dt>Plan</dt><dd>' + (monthly ? 'Monthly · 30 days' : 'Annual · 365 days') + '</dd></div>'
            + '<div><dt>Action</dt><dd>' + (renewing ? 'Renew membership' : 'Purchase membership') + '</dd></div></dl>'
            + '<div class="member-actions"><button type="button" data-pay>Pay with Alipay</button>'
            + '<button type="button" class="secondary" data-back>Back</button></div>'
            + '<p role="status"></p></div></section>';
        host.querySelector('h1').tabIndex = -1;
        host.querySelector('h1').focus();
        var pay = host.querySelector('[data-pay]');
        var back = host.querySelector('[data-back]');
        var message = host.querySelector('[role="status"]');
        back.onclick = function () { renderMember(host, onLogin, plan); };
        pay.onclick = async function () {
            if (pay.disabled) return;
            pay.disabled = true;
            back.disabled = true;
            message.textContent = 'Processing payment…';
            try {
                var response = await api.request('POST', '/api/account/' + (renewing ? 'renew' : 'membership'),
                    { method: 'Alipay', amount: amount, plan: plan });
                if (!api.isOk(response)) {
                    message.textContent = api.errorText(response);
                    return;
                }
                var data = response.data;
                if (data.processed !== false) {
                    current = data;
                    if (host.isConnected) renderMember(host, onLogin, plan, 'Payment received. Membership updated.');
                    return;
                }
                // 真实支付宝：服务端只创建了交易，付款要用户自己去收银台完成
                if (data.paymentUrl) {
                    message.textContent = 'Opening Alipay. Finish the payment, then return to this page…';
                    window.open(data.paymentUrl, '_blank', 'noopener');
                } else {
                    message.textContent = 'Payment is pending. Check again in a moment…';
                }
                var confirmed = await waitForPayment();
                if (!host.isConnected) return;
                if (confirmed) {
                    current = confirmed;
                    renderMember(host, onLogin, plan, 'Payment received. Membership updated.');
                } else {
                    message.textContent = 'Still waiting for the payment. '
                        + 'If you have paid, click Pay again to check the status.';
                }
            } finally {
                pay.disabled = false;
                back.disabled = false;
            }
        };
    }

    /**
     * 轮询 /api/account/membership/confirm，直到网关确认已付或超时。
     * 返回最终的账号数据（active 为真），超时返回 null。
     */
    async function waitForPayment() {
        for (var attempt = 0; attempt < 20; attempt += 1) {
            await new Promise(function (resolve) { setTimeout(resolve, 3000); });
            var response = await api.request('POST', '/api/account/membership/confirm', {});
            if (api.isOk(response) && response.data && response.data.processed !== false) {
                return response.data;
            }
        }
        return null;
    }

    async function renderMemberCentre(host, onLogin) {
        host.innerHTML = '<p role="status">Loading account…</p>';
        var account = await session();
        if (!host.isConnected) return;
        if (account) renderMember(host, onLogin);
        else renderGuest(host, onLogin, 'login');
    }

    function clearSession() {
        loaded = false;
        current = null;
    }

    return { session: session, clearSession: clearSession, renderMemberCentre: renderMemberCentre };
})();
