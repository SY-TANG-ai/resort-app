/* English calendar for the room search date fields. */
window.ResortDate = (function () {
    'use strict';

    var monthLabel = new Intl.DateTimeFormat('en', { month: 'long', year: 'numeric', timeZone: 'UTC' });
    var dayLabel = new Intl.DateTimeFormat('en', { dateStyle: 'full', timeZone: 'UTC' });

    function parse(value) {
        if (!/^\d{4}-\d{2}-\d{2}$/.test(value) || value.startsWith('0000')) return null;
        var date = new Date(value + 'T00:00:00Z');
        return Number.isFinite(date.getTime()) && date.toISOString().slice(0, 10) === value ? date : null;
    }

    function field(id, label) {
        return '<div class="date-field"><label for="' + id + '">' + label + '</label>'
            + '<div class="date-entry"><input id="' + id + '" placeholder="YYYY-MM-DD" required maxlength="10">'
            + '<button type="button" class="secondary" aria-haspopup="dialog" aria-label="Choose ' + label.toLowerCase() + ' date">'
            + '<svg viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true">'
            + '<rect x="4" y="6" width="16" height="14" rx="2"/><path d="M4 10h16M8 3v5m8-5v5"/></svg></button></div></div>';
    }

    function resortToday() {
        var parts = new Intl.DateTimeFormat('en', { timeZone: 'Asia/Shanghai', year: 'numeric', month: '2-digit', day: '2-digit' })
            .formatToParts(new Date());
        return ['year', 'month', 'day'].map(function (type) {
            return parts.find(function (part) { return part.type === type; }).value;
        }).join('-');
    }

    function attach(input, minDate) {
        var trigger = input.nextElementSibling;
        var dialog = document.createElement('dialog');
        dialog.className = 'date-calendar panel';
        dialog.setAttribute('aria-label', trigger.getAttribute('aria-label'));
        dialog.innerHTML = '<div class="date-calendar-header">'
            + '<button type="button" class="secondary" aria-label="Previous month">‹</button>'
            + '<strong aria-live="polite"></strong>'
            + '<button type="button" class="secondary" aria-label="Next month">›</button></div>'
            + '<div class="date-calendar-days"></div>'
            + '<button type="button" class="secondary date-close">Close</button>';
        input.closest('.date-field').append(dialog);
        var [previous, next, close] = dialog.querySelectorAll('button');
        var days = dialog.querySelector('.date-calendar-days');
        var month;

        function render() {
            dialog.querySelector('strong').textContent = monthLabel.format(month);
            var headings = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'];
            days.innerHTML = headings.map(function (name) { return '<span>' + name + '</span>'; }).join('')
                + '<span aria-hidden="true"></span>'.repeat(month.getUTCDay());
            var selected = null;
            for (var date = new Date(month); date.getUTCMonth() === month.getUTCMonth(); date.setUTCDate(date.getUTCDate() + 1)) {
                var iso = date.toISOString().slice(0, 10);
                var button = document.createElement('button');
                button.type = 'button';
                button.className = 'secondary';
                button.textContent = date.getUTCDate();
                button.dataset.date = iso;
                button.disabled = Boolean(minDate && iso < minDate());
                button.setAttribute('aria-label', dayLabel.format(date));
                button.setAttribute('aria-pressed', String(input.value === iso));
                if (input.value === iso && !button.disabled) selected = button;
                days.append(button);
            }
            previous.disabled = month.toISOString().startsWith('0001-01')
                || Boolean(minDate && month.toISOString().slice(0, 7) <= minDate().slice(0, 7));
            next.disabled = month.toISOString().startsWith('9999-12');
            return selected || days.querySelector('button:not(:disabled)') || close;
        }

        trigger.addEventListener('click', function () {
            var minimum = minDate ? minDate() : resortToday();
            var date = parse(input.value);
            month = date && (!minDate || input.value >= minimum) ? date : parse(minimum);
            month.setUTCDate(1);
            var first = render();
            dialog.showModal();
            first.focus();
        });
        previous.addEventListener('click', function () { month.setUTCMonth(month.getUTCMonth() - 1); render(); });
        next.addEventListener('click', function () { month.setUTCMonth(month.getUTCMonth() + 1); render(); });
        close.addEventListener('click', function () { dialog.close(); });
        days.addEventListener('click', function (event) {
            var day = event.target.closest('button[data-date]');
            if (!day || day.disabled) return;
            input.value = day.dataset.date;
            input.setCustomValidity('');
            input.dispatchEvent(new Event('input', { bubbles: true }));
            dialog.close();
            input.focus();
        });
        input.addEventListener('input', function () { input.setCustomValidity(''); });
        input.addEventListener('invalid', function () {
            if (input.validity.valueMissing) input.setCustomValidity('Enter a date as YYYY-MM-DD.');
        });
    }

    return { field: field, attach: attach, parse: parse, today: resortToday };
})();
