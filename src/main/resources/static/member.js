/*
 * member.js — 会员域的前端模块（开发指南 §2.3「前端 member.js」）。
 *
 * 约定：
 *  - 只通过 window.ResortApi 访问后端；api.js 归成员 2，本文件不修改它。
 *    api.js 目前只封装了 login，注册/重置/购卡/续费在这里用 ResortApi.request 直接补上。
 *  - 失败信息必须包含三件事：发生了什么、这次操作是否生效、下一步能做什么（开发指南 §4 阶段 D）。
 *  - 页面状态用文字表达，颜色只是辅助（DS-UI-05）；操作都挂在可见按钮上，不依赖 hover（DS-UI-06）。
 *
 * 接线说明：index.html 归成员 2，本文件引入与否由他在集成时决定。
 */
window.ResortMember = (function () {
    'use strict';

    var api = window.ResortApi;

    /** 端点（api-contract.md §4）：C-01 / C-03 / C-04 / C-05；C-02 走 api.login。 */
    var ENDPOINTS = {
        register: '/api/members/register',
        passwordReset: '/api/members/password-reset',
        membership: function (memberId) { return '/api/members/' + encodeURIComponent(memberId) + '/membership'; },
        renew: function (memberId) { return '/api/members/' + encodeURIComponent(memberId) + '/renew'; }
    };

    /**
     * 会员费按档位定价（契约 §1.4 / §1.5 第 3 条、AmountDue）：
     * MONTH = 30 天 / 10 元，YEAR = 365 天 / 100 元。
     * 价格只在服务端校验，这里仅用于展示与发请求，改价要同时改 AmountDue。
     */
    var PLAN_PRICES = { MONTH: 10, YEAR: 100 };

    /** 当前页面掌握的会员状态；购买/续费成功后立刻更新，不用重新登录（DS-RUN-06）。 */
    var state = {
        memberId: null,
        active: false,
        expiryDate: null,
        resetOffered: false
    };

    // ---------------------------------------------------------------- API

    function register(payload) {
        return api.request('POST', ENDPOINTS.register, payload);
    }

    function login(email, password) {
        return api.login(email, password).then(function (envelope) {
            if (api.isOk(envelope)) {
                state.memberId = envelope.data.memberId;
                state.active = envelope.data.isMember === true;
                state.resetOffered = envelope.data.resetOffered === true;
            }
            return envelope;
        });
    }

    function requestPasswordReset(email) {
        return api.request('POST', ENDPOINTS.passwordReset, { email: email });
    }

    function buyMembership(memberId, plan, amount) {
        return chargeMembership(ENDPOINTS.membership(memberId), memberId, plan, amount, '购买');
    }

    function renew(memberId, plan, amount) {
        return chargeMembership(ENDPOINTS.renew(memberId), memberId, plan, amount, '续费');
    }

    /**
     * 会员费统一走一口价（AmountDue.MEMBERSHIP_FEE），plan 只决定时长：
     * MONTH = 30 天，YEAR = 365 天（契约 §4.1）。价格若将来按档位区分，只需改这里的展示与 AmountDue。
     */
    function chargeMembership(path, memberId, plan, amount, action) {
        return api.request('POST', path, { method: 'Alipay', amount: amount, plan: plan })
            .then(function (envelope) {
                if (api.isOk(envelope)) {
                    state.memberId = envelope.data.memberId;
                    state.active = envelope.data.active === true;
                    state.expiryDate = envelope.data.expiryDate;
                }
                return envelope;
            });
    }

    // ---------------------------------------------------------------- 文案

    /** 把 envelope 变成一段能直接显示的话：问题 + 是否生效 + 恢复动作。 */
    function describeFailure(envelope, action) {
        var detail = api.errorText ? api.errorText(envelope, '') : '';
        var code = envelope && envelope.error ? envelope.error.code : '';
        var next = '请稍后重试；如果反复失败，请联系管理员。';
        if (code === 'DUPLICATE_EMAIL') {
            next = '这个邮箱已经注册过了，可以直接登录，或换一个邮箱。';
        } else if (code === 'INVALID_CREDENTIALS') {
            next = '请重新输入密码。连续失败 5 次后，页面会提供「发送重置邮件」。';
        } else if (code === 'MEMBER_NOT_FOUND') {
            next = '该邮箱还没有会员账号，请先注册。';
        } else if (code === 'AMOUNT_MISMATCH' || code === 'INVALID_PAYMENT_METHOD') {
            next = '本次没有扣款、会员状态未改变，请按页面显示的金额用支付宝重新支付。';
        } else if (code === 'NOT_LOGGED_IN') {
            next = '请先登录，且只能操作自己的账号。';
        } else if (code === 'VALIDATION_ERROR') {
            next = '请按提示检查填写内容后重新提交。';
        }
        return '【' + action + '没有成功】' + (detail || '服务端返回了错误。') + ' ' + next;
    }

    function describeSuccess(action, data) {
        if (action === '购买' || action === '续费') {
            return '【' + action + '成功】会员已生效，到期日 ' + data.expiryDate + '，可用会员价订房。';
        }
        if (action === '注册') {
            return '【注册成功】账号 ' + data.email + ' 已创建，确认邮件已发送，请登录。';
        }
        if (action === '重置密码') {
            return '【重置邮件已发送】请查收临时密码，用它登录后尽快修改。';
        }
        return '【' + action + '成功】';
    }

    // ---------------------------------------------------------------- 会员中心

    /** 会员中心的文字状态；颜色只是辅助，状态本身用文字说清（DS-UI-05）。 */
    function statusText() {
        if (state.memberId === null) {
            return '未登录';
        }
        if (!state.active) {
            return '已登录，会员未生效';
        }
        return '会员生效中，到期日 ' + (state.expiryDate || '以购买记录为准');
    }

    /**
     * 渲染会员中心到给定容器。container 可以是元素或选择器。
     * 返回的按钮直接绑定动作，失败时把 describeFailure 的文案写进同页提示区。
     */
    function renderMemberCentre(container, options) {
        var host = typeof container === 'string' ? document.querySelector(container) : container;
        if (!host) {
            return;
        }
        var opts = options || {};

        var html = ''
            + '<section class="member-centre" aria-label="会员中心">'
            + '<h2>会员中心</h2>'
            + '<p class="member-status" role="status">当前状态：' + statusText() + '</p>'
            + '<p class="member-help">会员价按标准价的 90% 计算；余额与到期日以服务端为准。</p>';

        if (state.memberId !== null) {
            html += '<label for="member-plan">会员时长</label>'
                + '<select id="member-plan">'
                + '<option value="MONTH" data-amount="' + PLAN_PRICES.MONTH + '">月卡（30 天，¥' + PLAN_PRICES.MONTH + '）</option>'
                + '<option value="YEAR" selected data-amount="' + PLAN_PRICES.YEAR + '">年卡（365 天，¥' + PLAN_PRICES.YEAR + '）</option>'
                + '</select>'
                + '<button type="button" data-member-action="buy">购买会员</button>'
                + '<button type="button" data-member-action="renew">续费</button>';
        }
        if (state.resetOffered) {
            html += '<button type="button" data-member-action="reset">发送重置邮件</button>';
        }
        html += '<p class="member-message" role="alert"></p>'
            + '</section>';

        host.innerHTML = html;

        var message = host.querySelector('.member-message');
        var status = host.querySelector('.member-status');

        host.addEventListener('click', function (event) {
            var button = event.target.closest('[data-member-action]');
            if (!button) {
                return;
            }
            var action = button.getAttribute('data-member-action');
            var planSelect = host.querySelector('#member-plan');
            var plan = planSelect ? planSelect.value : 'YEAR';
            var amount = planSelect
                ? Number(planSelect.options[planSelect.selectedIndex].getAttribute('data-amount'))
                : PLAN_PRICES.YEAR;
            button.disabled = true;
            message.textContent = '正在处理…';

            var promise;
            if (action === 'buy') {
                promise = buyMembership(state.memberId, plan, amount).then(function (envelope) {
                    message.textContent = api.isOk(envelope)
                        ? describeSuccess('购买', envelope.data)
                        : describeFailure(envelope, '购买');
                    status.textContent = '当前状态：' + statusText();
                });
            } else if (action === 'renew') {
                promise = renew(state.memberId, plan, amount).then(function (envelope) {
                    message.textContent = api.isOk(envelope)
                        ? describeSuccess('续费', envelope.data)
                        : describeFailure(envelope, '续费');
                    status.textContent = '当前状态：' + statusText();
                });
            } else if (action === 'reset') {
                promise = requestPasswordReset(opts.email || '').then(function (envelope) {
                    message.textContent = api.isOk(envelope)
                        ? describeSuccess('重置密码', envelope.data)
                        : describeFailure(envelope, '重置密码');
                });
            }

            if (promise && promise.finally) {
                promise.finally(function () { button.disabled = false; });
            } else {
                button.disabled = false;
            }
        });
    }

    return {
        state: state,
        register: register,
        login: login,
        requestPasswordReset: requestPasswordReset,
        buyMembership: buyMembership,
        renew: renew,
        statusText: statusText,
        describeFailure: describeFailure,
        renderMemberCentre: renderMemberCentre
    };
})();
