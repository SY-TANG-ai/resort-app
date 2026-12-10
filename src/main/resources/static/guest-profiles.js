window.ResortGuestProfiles = (function () {
    'use strict';

    var api = window.ResortApi;
    var path = '/api/account/guest-profiles';
    var fields = [
        ['name', 'Full name', 'text', 80],
        ['identityNumber', 'ID number', 'text', 40],
        ['phone', 'Phone', 'tel', 30],
        ['email', 'Email', 'email', 120]
    ];

    function editor(host, onCreated, initial) {
        host.innerHTML = '<form><div class="customer-fields">' + fields.map(function (field) {
            return '<label>' + field[1] + ' <input name="' + field[0] + '" type="' + field[2]
                + '" maxlength="' + field[3] + '" required></label>';
        }).join('') + '<button type="submit">Save Guest Profile</button></div><p role="status"></p></form>';
        var form = host.querySelector('form');
        if (initial) fields.forEach(function (field) { form.elements[field[0]].value = initial[field[0]] || ''; });
        form.onsubmit = async function (event) {
            event.preventDefault();
            var button = form.querySelector('button');
            var message = form.querySelector('[role="status"]');
            button.disabled = true;
            try {
                var response = await api.request('POST', path, Object.fromEntries(new FormData(form)));
                if (!form.isConnected) return;
                if (api.isOk(response)) onCreated(response.data);
                else message.textContent = api.errorText(response);
            } finally {
                button.disabled = false;
            }
        };
        return form;
    }

    function showProfiles(list, profiles) {
        list.replaceChildren();
        if (!profiles.length) {
            list.textContent = 'You have no saved guest profiles.';
            return;
        }
        profiles.forEach(function (profile) {
            var card = document.createElement('section');
            card.className = 'panel';
            var title = document.createElement('h2');
            title.textContent = profile.details.name;
            var details = document.createElement('dl');
            details.className = 'details';
            fields.slice(1).forEach(function (field) {
                var row = document.createElement('div');
                var label = document.createElement('dt');
                var value = document.createElement('dd');
                label.textContent = field[1];
                value.textContent = profile.details[field[0]];
                row.append(label, value);
                details.append(row);
            });
            card.append(title, details);
            list.append(card);
        });
    }

    async function renderPage(host, signIn) {
        host.innerHTML = '<h1>Guest Profiles</h1><p role="status">Loading guest profiles…</p>'
            + '<section class="panel" hidden><h2>New Guest Profile</h2><div data-profile-editor></div></section>'
            + '<div data-profile-list></div>';
        var message = host.querySelector('[role="status"]');
        var response = await api.request('GET', path);
        if (!host.isConnected) return;
        if (response.error?.code === 'NOT_LOGGED_IN') {
            host.innerHTML = '<div class="account-auth"><section class="panel account-auth-card order-signin">'
                + '<h1>Guest Profiles</h1><p>Sign in to manage your saved guests.</p><button type="button">Sign In</button></section></div>';
            host.querySelector('button').onclick = signIn;
            return;
        }
        if (!api.isOk(response)) {
            message.textContent = api.errorText(response);
            return;
        }
        var profiles = response.data;
        var list = host.querySelector('[data-profile-list]');
        var formHost = host.querySelector('[data-profile-editor]');
        message.textContent = '';
        formHost.parentElement.hidden = false;
        showProfiles(list, profiles);
        editor(formHost, function (profile) {
            profiles.unshift(profile);
            showProfiles(list, profiles);
            formHost.querySelector('form').reset();
            message.textContent = 'Guest profile saved.';
        });
    }

    async function attachToBooking(host, bookingForm, dialog) {
        var select = host.querySelector('select');
        var status = host.querySelector('[role="status"]');
        var ids = { name: 'g-name', identityNumber: 'g-identity', phone: 'g-phone', email: 'g-email' };
        var profiles = new Map();

        function setFields(details) {
            fields.forEach(function (field) {
                bookingForm.querySelector('#' + ids[field[0]]).value = details[field[0]] || '';
            });
        }

        function add(profile) {
            if (profiles.has(profile.id)) return;
            profiles.set(profile.id, profile.details);
            select.add(new Option(profile.details.name + ' · ID ending ' + profile.details.identityNumber.slice(-4), profile.id));
        }

        select.onchange = function () { setFields(profiles.get(select.value) || {}); };
        host.querySelector('button').onclick = function () {
            var draft = Object.fromEntries(fields.map(function (field) {
                return [field[0], bookingForm.querySelector('#' + ids[field[0]]).value];
            }));
            var form = editor(dialog.querySelector('[data-profile-editor]'), function (profile) {
                add(profile);
                select.value = profile.id;
                setFields(profile.details);
                dialog.close();
                status.textContent = 'Guest profile saved and selected.';
            }, draft);
            dialog.showModal();
            form.elements.name.focus();
        };

        var response = await api.request('GET', path);
        if (!host.isConnected) return;
        if (api.isOk(response)) response.data.forEach(add);
        else status.textContent = api.errorText(response);
    }

    return { renderPage: renderPage, attachToBooking: attachToBooking };
})();
