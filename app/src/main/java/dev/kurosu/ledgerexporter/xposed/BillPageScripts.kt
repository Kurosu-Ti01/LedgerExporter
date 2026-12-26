package dev.kurosu.ledgerexporter.xposed

/**
 * 注入到宿主账单页的脚本。
 *
 * 只使用页面里已有的 `XMLHttpRequest` / `fetch` / JS 桥，不发起任何主动请求，
 * 因此不会改变宿主的请求节奏；`window.__ledgerHooked` 保证重复注入无副作用。
 *
 * 导出入口和导出面板都跑在宿主 H5 页面内部（Shadow DOM 隔离样式），
 * 不通过 Android 悬浮窗覆盖宿主页面；入口优先尝试挂进页面右上角的操作区，
 * 找不到可靠挂载点时退化为账单内容区顶部的内嵌入口。
 */
internal object BillPageScripts {

    private const val PLATFORM_TOKEN = "__LEDGER_PLATFORM__"

    /** 让页面自己平滑滚到底部，触发宿主原生的分页加载。 */
    private const val SCROLL_FUNCTION = """
window.__ledgerScrollNextPage = function () {
  try {
    var candidates = [];
    if (document.scrollingElement) candidates.push(document.scrollingElement);
    candidates.push(document.documentElement);
    candidates.push(document.body);
    var nodes = document.querySelectorAll('div,ul,section,main');
    for (var i = 0; i < nodes.length; i++) {
      var el = nodes[i];
      if (el && (el.scrollHeight - el.clientHeight) > 200 && el.clientHeight > 200) candidates.push(el);
    }
    var scrolled = false;
    for (var j = 0; j < candidates.length; j++) {
      var target = candidates[j];
      if (!target || (target.scrollHeight - target.clientHeight) < 20) continue;
      try {
        target.scrollTo({ top: target.scrollHeight, behavior: 'smooth' });
      } catch (e) {
        target.scrollTop = target.scrollHeight;
      }
      scrolled = true;
    }
    if (!scrolled) window.scrollTo(0, document.body ? document.body.scrollHeight : 0);
    return true;
  } catch (e) {
    return false;
  }
};
"""

    private const val PAGE_UI_SCRIPT = """
(function () {
  if (window.__ledgerUiInstalled) { return; }
  window.__ledgerUiInstalled = true;

  var platform = '__LEDGER_PLATFORM__';
  var state = {
    defaultMonths: 6,
    includeBom: true,
    guardLongNumbers: true,
    platform: '',
    title: '导出账单',
    running: false,
    status: ''
  };
  var accent = platform === 'ALIPAY' ? '#1677FF' : '#07C160';
  var accentSoft = platform === 'ALIPAY' ? '#E8F3FF' : '#E7F8EF';
  var accentBorder = platform === 'ALIPAY' ? '#9CC7FF' : '#8FE0B4';
  var accentShadow = platform === 'ALIPAY' ? 'rgba(22, 119, 255, 0.28)' : 'rgba(7, 193, 96, 0.28)';
  var calendarRadius = platform === 'ALIPAY' ? '20px' : '16px';
  var fontFamily = 'sans-serif';
  var radius = '8px';
  var modalHost = null;
  var modalShadow = null;
  var startInput = null;
  var endInput = null;
  var ignoreZeroInput = null;
  var ignoreRefundInput = null;
  var statusNode = null;
  var actionButton = null;
  var titleNode = null;
  var calendarOverlay = null;
  var calendarTitleNode = null;
  var calendarGridNode = null;
  var calendarTarget = null;
  var calendarYear = 0;
  var calendarMonth = 0;
  var calendarMode = 'days';
  var calendarDaysNode = null;
  var calendarChoiceNode = null;
  var calendarRangeStart = 0;

  function pad2(value) { return value < 10 ? '0' + value : String(value); }

  function isoDay(date) {
    return date.getFullYear() + '-' + pad2(date.getMonth() + 1) + '-' + pad2(date.getDate());
  }

  function defaultStartDay(months) {
    var value = Number(months);
    if (!isFinite(value) || value < 1) value = 1;
    if (value > 36) value = 36;
    var date = new Date();
    date.setHours(0, 0, 0, 0);
    date.setMonth(date.getMonth() - value);
    return isoDay(date);
  }

  function todayDay() {
    var date = new Date();
    date.setHours(0, 0, 0, 0);
    return isoDay(date);
  }

  function parseDayMillis(value) {
    if (!value) return 0;
    var parts = String(value).split('-');
    if (parts.length !== 3) return 0;
    var year = Number(parts[0]);
    var month = Number(parts[1]);
    var day = Number(parts[2]);
    if (!year || !month || !day) return 0;
    var date = new Date(year, month - 1, day, 0, 0, 0, 0);
    var millis = date.getTime();
    return isFinite(millis) ? millis : 0;
  }

  function nextDayMillis(value) {
    if (!value) return 0;
    var parts = String(value).split('-');
    if (parts.length !== 3) return 0;
    var year = Number(parts[0]);
    var month = Number(parts[1]);
    var day = Number(parts[2]);
    if (!year || !month || !day) return 0;
    var date = new Date(year, month - 1, day + 1, 0, 0, 0, 0);
    var millis = date.getTime();
    return isFinite(millis) ? millis : 0;
  }

  function sendUiEvent(name, data) {
    try {
      if (window.__ledgerPush) {
        window.__ledgerPush({ type: 'ui', event: name, data: data || {} });
      }
    } catch (e) {}
  }

  function detectTheme() {
    try {
      if (document.body) {
        var bodyStyle = window.getComputedStyle(document.body);
        if (bodyStyle.fontFamily) fontFamily = bodyStyle.fontFamily;
      }
      var sample = document.querySelector('button, [role="button"], a');
      if (sample) {
        var sampleStyle = window.getComputedStyle(sample);
        if (sampleStyle.borderRadius && sampleStyle.borderRadius !== '0px') {
          radius = sampleStyle.borderRadius;
        }
      }
    } catch (e) {}
  }

  function findWechatSearchButton() {
    try {
      var nodes = document.querySelectorAll('button, a, div, span, p');
      var best = null;
      var bestLen = 1e9;
      var limit = Math.min(nodes.length, 2500);
      for (var i = 0; i < limit; i++) {
        var el = nodes[i];
        var raw = String(el.innerText || el.textContent || '').replace(/\s+/g, '');
        if (raw !== '查找交易') continue;
        var len = raw.length;
        if (len >= bestLen) continue;
        var rect = el.getBoundingClientRect();
        if (rect.width < 8 || rect.height < 8) continue;
        best = el;
        bestLen = len;
      }
      return best;
    } catch (e) {
      return null;
    }
  }

  function positionWechatEntry() {
    if (platform !== 'WECHAT') return;
    try {
      var target = findWechatSearchButton();
      var button = document.getElementById('__ledger-wechat-entry');
      if (!target) {
        if (button) button.style.display = 'none';
        return;
      }
      var pill = target;
      for (var depth = 0; depth < 3; depth++) {
        var parent = pill.parentElement;
        if (!parent) break;
        var parentText = String(parent.innerText || parent.textContent || '').replace(/\s+/g, '');
        if (parentText === '查找交易') {
          pill = parent;
        } else {
          break;
        }
      }
      var rect = pill.getBoundingClientRect();
      if (rect.width < 8 || rect.height < 8 || rect.bottom < 0 || rect.top > (window.innerHeight || 800)) {
        if (button) button.style.display = 'none';
        return;
      }
      if (!button) {
        var style = window.getComputedStyle(pill);
        button = document.createElement('button');
        button.id = '__ledger-wechat-entry';
        button.type = 'button';
        button.textContent = '导出';
        var background = style.backgroundColor;
        if (!background || background === 'transparent' || background === 'rgba(0, 0, 0, 0)') {
          background = '#f2f2f2';
        }
        var borderRadius = style.borderRadius;
        if (!borderRadius || borderRadius === '0px') borderRadius = '18px';
        button.style.cssText = [
          'display:inline-flex', 'align-items:center', 'justify-content:center',
          'border:none', 'outline:none', 'background:' + background,
          'color:#07C160', 'font-family:' + (style.fontFamily || 'sans-serif'),
          'font-size:' + (style.fontSize || '14px'), 'font-weight:600',
          'line-height:1.2', 'white-space:nowrap', 'border-radius:' + borderRadius,
          'visibility:visible', 'opacity:1', 'box-sizing:border-box'
        ].join(';');
        button.addEventListener('click', function (event) {
          event.stopPropagation();
          openPanel();
        });
        document.body.appendChild(button);
      }
      button.style.display = 'inline-flex';
      button.style.position = 'fixed';
      button.style.left = (rect.right + 8) + 'px';
      button.style.top = rect.top + 'px';
      button.style.height = rect.height + 'px';
      button.style.padding = '0 14px';
      button.style.zIndex = '2147483640';
    } catch (e) {}
  }

  function ensureWechatEntry() {
    if (platform !== 'WECHAT') return;
    positionWechatEntry();
    setInterval(positionWechatEntry, 500);
  }

  function applyHostTheme(host) {
    host.style.setProperty('--le-accent', accent);
    host.style.setProperty('--le-accent-soft', accentSoft);
    host.style.setProperty('--le-accent-border', accentBorder);
    host.style.setProperty('--le-accent-shadow', accentShadow);
    host.style.setProperty('--le-cal-radius', calendarRadius);
    host.style.setProperty('--le-radius', radius);
    host.style.setProperty('--le-font', fontFamily);
  }

  function createShadowHost(id) {
    var host = document.createElement('div');
    host.id = id;
    host.setAttribute('data-ledger', 'ui');
    if (host.attachShadow) {
      return { host: host, root: host.attachShadow({ mode: 'open' }) };
    }
    return { host: host, root: host };
  }

  function baseStyles() {
    return [
      ':host { --le-accent: ' + accent + '; --le-accent-soft: ' + accentSoft + '; --le-accent-border: ' + accentBorder + '; --le-accent-shadow: ' + accentShadow + '; --le-cal-radius: ' + calendarRadius + '; --le-radius: ' + radius + '; --le-font: ' + fontFamily + '; }',
      '* { box-sizing: border-box; }',
      '.le-entry {',
      '  display: inline-flex; align-items: center; justify-content: center;',
      '  font-family: var(--le-font); font-size: 13px; line-height: 1;',
      '  color: var(--le-accent); background: rgba(0, 0, 0, 0.04);',
      '  border: 1px solid rgba(0, 0, 0, 0.08); border-radius: var(--le-radius);',
      '  padding: 7px 10px; cursor: pointer; white-space: nowrap;',
      '}',
      '.le-entry:active { opacity: 0.7; }',
      '.le-overlay {',
      '  position: absolute; top: 0; left: 0; right: 0; bottom: 0;',
      '  display: flex; align-items: center; justify-content: center;',
      '  background: rgba(0, 0, 0, 0.45); padding: 16px;',
      '}',
      '.le-card {',
      '  width: 320px; max-width: 86vw; background: #ffffff; color: #222222;',
      '  border-radius: var(--le-radius); padding: 20px 18px 14px;',
      '  box-shadow: 0 12px 40px rgba(0, 0, 0, 0.24);',
      '  font-family: var(--le-font);',
      '}',
      '.le-title { font-size: 17px; font-weight: 600; text-align: center; margin: 0 0 14px; }',
      '.le-row { display: flex; align-items: center; justify-content: space-between; margin: 12px 0; }',
      '.le-label { font-size: 14px; color: #333333; }',
      '.le-input {',
      '  width: 165px; padding: 7px 8px; font-size: 14px; font-family: var(--le-font);',
      '  color: #222222; background: #ffffff; border: 1px solid #dcdfe6;',
      '  border-radius: 6px; outline: none;',
      '}',
      '.le-input:focus { border-color: var(--le-accent); }',
      '.le-input:disabled { opacity: 0.55; }',
      '.le-cal {',
      '  position: absolute; top: 0; left: 0; right: 0; bottom: 0;',
      '  display: flex; align-items: center; justify-content: center;',
      '  background: rgba(0, 0, 0, 0.38); padding: 16px;',
      '  animation: le-cal-fade 160ms ease-out;',
      '}',
      '@keyframes le-cal-fade { from { opacity: 0; } to { opacity: 1; } }',
      '.le-cal-card {',
      '  width: 336px; max-width: 90vw; background: #ffffff; color: #1f2329;',
      '  border-radius: var(--le-cal-radius); padding: 16px 16px 10px;',
      '  box-shadow: 0 18px 48px rgba(0, 0, 0, 0.22), 0 2px 8px rgba(0, 0, 0, 0.08);',
      '  font-family: var(--le-font); animation: le-cal-pop 180ms ease-out;',
      '}',
      '@keyframes le-cal-pop {',
      '  from { opacity: 0; transform: translateY(10px) scale(0.97); }',
      '  to { opacity: 1; transform: none; }',
      '}',
      '.le-cal-head { display: flex; align-items: center; justify-content: space-between; margin-bottom: 10px; }',
      '.le-cal-title {',
      '  display: inline-flex; align-items: center; gap: 4px;',
      '  border: none; background: transparent; padding: 6px 10px; border-radius: 10px;',
      '  font-family: var(--le-font); font-size: 17px; font-weight: 600; line-height: 1.2;',
      '  color: #1f2329; letter-spacing: 0.2px; cursor: pointer;',
      '  -webkit-tap-highlight-color: transparent;',
      '}',
      '.le-cal-title:active { background: var(--le-accent-soft); }',
      '.le-cal-title.is-static { cursor: default; }',
      '.le-cal-title.is-static:active { background: transparent; }',
      '.le-cal-title.is-link::after {',
      '  content: ""; width: 6px; height: 6px; margin-left: 2px;',
      '  border-right: 1.5px solid #86909c; border-bottom: 1.5px solid #86909c;',
      '  transform: rotate(45deg) translateY(-2px);',
      '}',
      '.le-cal-nav {',
      '  width: 36px; height: 36px; display: inline-flex; align-items: center; justify-content: center;',
      '  border: none; background: transparent; color: #4e5969;',
      '  border-radius: 50%; cursor: pointer;',
      '}',
      '.le-cal-nav:active { background: var(--le-accent-soft); color: var(--le-accent); }',
      '.le-cal-week, .le-cal-grid { display: grid; grid-template-columns: repeat(7, 1fr); }',
      '.le-cal-week span { text-align: center; font-size: 12px; font-weight: 500; color: #86909c; padding: 6px 0 4px; }',
      '.le-cal-grid { row-gap: 2px; }',
      '.le-cal-day {',
      '  width: 38px; max-width: 100%; height: 38px; justify-self: center;',
      '  border: none; background: transparent; border-radius: 50%;',
      '  font-family: var(--le-font); font-size: 14px; color: #1f2329; cursor: pointer;',
      '  -webkit-tap-highlight-color: transparent;',
      '}',
      '.le-cal-day:active { background: var(--le-accent-soft); }',
      '.le-cal-day.is-muted { color: #c9cdd4; }',
      '.le-cal-day.is-today { color: var(--le-accent); font-weight: 600; box-shadow: inset 0 0 0 1px var(--le-accent-border); }',
      '.le-cal-day.is-selected {',
      '  background: var(--le-accent); color: #ffffff; font-weight: 600;',
      '  box-shadow: 0 4px 12px var(--le-accent-shadow);',
      '}',
      '.le-cal-day.is-selected:active { background: var(--le-accent); opacity: 0.85; }',
      '.le-cal-choice {',
      '  display: none; grid-template-columns: repeat(3, 1fr); row-gap: 6px;',
      '  padding: 4px 0 6px;',
      '}',
      '.le-cal-pick {',
      '  height: 44px; border: none; background: transparent; border-radius: 12px;',
      '  font-family: var(--le-font); font-size: 14px; color: #1f2329; cursor: pointer;',
      '  -webkit-tap-highlight-color: transparent;',
      '}',
      '.le-cal-pick:active { background: var(--le-accent-soft); }',
      '.le-cal-pick.is-current { color: var(--le-accent); font-weight: 600; }',
      '.le-cal-pick.is-selected {',
      '  background: var(--le-accent); color: #ffffff; font-weight: 600;',
      '  box-shadow: 0 4px 12px var(--le-accent-shadow);',
      '}',
      '.le-cal-pick.is-selected:active { opacity: 0.85; }',
      '.le-cal-foot {',
      '  display: flex; align-items: center; justify-content: space-between;',
      '  margin-top: 10px; padding-top: 10px; border-top: 1px solid #f0f2f5;',
      '}',
      '.le-cal-action {',
      '  border: none; background: transparent; font-family: var(--le-font); font-size: 14px;',
      '  color: #86909c; padding: 8px 10px; border-radius: 10px; cursor: pointer;',
      '}',
      '.le-cal-action:active { background: rgba(0, 0, 0, 0.05); }',
      '.le-cal-action.is-accent { color: var(--le-accent); font-weight: 600; }',
      '.le-check {',
      '  display: flex; align-items: center; gap: 8px; margin: 10px 0;',
      '  font-size: 13px; color: #333333; cursor: pointer;',
      '}',
      '.le-check input { width: 16px; height: 16px; accent-color: var(--le-accent); margin: 0; }',
      '.le-check input:disabled { opacity: 0.55; }',
      '.le-status { font-size: 12px; line-height: 1.5; color: #666666; min-height: 36px; margin-top: 10px; }',
      '.le-actions { display: flex; justify-content: flex-end; gap: 10px; margin-top: 10px; }',
      '.le-btn {',
      '  font-family: var(--le-font); font-size: 14px; line-height: 1;',
      '  padding: 9px 18px; border-radius: var(--le-radius); border: none; cursor: pointer;',
      '}',
      '.le-btn-secondary { background: #f2f3f5; color: #555555; }',
      '.le-btn-primary { background: var(--le-accent); color: #ffffff; }',
      '.le-btn:active { opacity: 0.75; }'
    ].join('\n');
  }

  function createDateInput() {
    var input = document.createElement('input');
    input.className = 'le-input';
    input.type = 'text';
    input.readOnly = true;
    input.placeholder = '请选择日期';
    input.style.cursor = 'pointer';
    input.addEventListener('click', function () {
      openCalendar(input);
    });
    return input;
  }

  function buildCalendar() {
    if (calendarOverlay || !modalShadow) return;
    calendarOverlay = document.createElement('div');
    calendarOverlay.className = 'le-cal';
    calendarOverlay.style.display = 'none';
    calendarOverlay.addEventListener('click', closeCalendar);

    var card = document.createElement('div');
    card.className = 'le-cal-card';
    card.addEventListener('click', function (event) {
      event.stopPropagation();
    });

    var head = document.createElement('div');
    head.className = 'le-cal-head';
    var prevButton = document.createElement('button');
    prevButton.className = 'le-cal-nav';
    prevButton.type = 'button';
    prevButton.setAttribute('aria-label', '上个月');
    prevButton.innerHTML = '<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"><path d="M15 18l-6-6 6-6"/></svg>';
    prevButton.addEventListener('click', function () {
      navigateCalendar(-1);
    });
    calendarTitleNode = document.createElement('button');
    calendarTitleNode.className = 'le-cal-title';
    calendarTitleNode.type = 'button';
    calendarTitleNode.addEventListener('click', function () {
      if (calendarMode === 'days') {
        calendarMode = 'months';
        renderCalendar();
      } else if (calendarMode === 'months') {
        calendarMode = 'years';
        calendarRangeStart = Math.floor((calendarYear - 1) / 12) * 12 + 1;
        renderCalendar();
      }
    });
    var nextButton = document.createElement('button');
    nextButton.className = 'le-cal-nav';
    nextButton.type = 'button';
    nextButton.setAttribute('aria-label', '下个月');
    nextButton.innerHTML = '<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"><path d="M9 18l6-6-6-6"/></svg>';
    nextButton.addEventListener('click', function () {
      navigateCalendar(1);
    });
    head.appendChild(prevButton);
    head.appendChild(calendarTitleNode);
    head.appendChild(nextButton);
    card.appendChild(head);

    var week = document.createElement('div');
    week.className = 'le-cal-week';
    var weekNames = ['日', '一', '二', '三', '四', '五', '六'];
    for (var i = 0; i < weekNames.length; i++) {
      var weekCell = document.createElement('span');
      weekCell.textContent = weekNames[i];
      week.appendChild(weekCell);
    }
    calendarDaysNode = document.createElement('div');
    calendarDaysNode.className = 'le-cal-days';
    calendarDaysNode.appendChild(week);

    calendarGridNode = document.createElement('div');
    calendarGridNode.className = 'le-cal-grid';
    calendarDaysNode.appendChild(calendarGridNode);
    card.appendChild(calendarDaysNode);

    calendarChoiceNode = document.createElement('div');
    calendarChoiceNode.className = 'le-cal-choice';
    card.appendChild(calendarChoiceNode);

    var foot = document.createElement('div');
    foot.className = 'le-cal-foot';
    var todayButton = document.createElement('button');
    todayButton.className = 'le-cal-action is-accent';
    todayButton.type = 'button';
    todayButton.textContent = '今天';
    todayButton.addEventListener('click', function () {
      if (!calendarTarget) return;
      calendarTarget.value = todayDay();
      closeCalendar();
    });
    var cancelButton = document.createElement('button');
    cancelButton.className = 'le-cal-action';
    cancelButton.type = 'button';
    cancelButton.textContent = '取消';
    cancelButton.addEventListener('click', closeCalendar);
    foot.appendChild(todayButton);
    foot.appendChild(cancelButton);
    card.appendChild(foot);

    calendarOverlay.appendChild(card);
    modalShadow.appendChild(calendarOverlay);
  }

  function renderCalendar() {
    if (!calendarGridNode || !calendarTitleNode) return;
    var daysMode = calendarMode === 'days';
    if (calendarDaysNode) calendarDaysNode.style.display = daysMode ? 'block' : 'none';
    if (calendarChoiceNode) calendarChoiceNode.style.display = daysMode ? 'none' : 'grid';
    if (daysMode) {
      calendarTitleNode.className = 'le-cal-title is-link';
      calendarTitleNode.textContent = calendarYear + '年' + (calendarMonth + 1) + '月';
      renderDays();
    } else if (calendarMode === 'months') {
      calendarTitleNode.className = 'le-cal-title is-link';
      calendarTitleNode.textContent = calendarYear + '年';
      renderMonths();
    } else {
      calendarTitleNode.className = 'le-cal-title is-static';
      calendarTitleNode.textContent = calendarRangeStart + '年 - ' + (calendarRangeStart + 11) + '年';
      renderYears();
    }
  }

  function renderDays() {
    calendarGridNode.textContent = '';
    var firstDay = new Date(calendarYear, calendarMonth, 1).getDay();
    var selectedDay = calendarTarget ? calendarTarget.value : '';
    var todayKey = todayDay();
    for (var index = 0; index < 42; index++) {
      var cellDate = new Date(calendarYear, calendarMonth, 1 - firstDay + index);
      var dayButton = document.createElement('button');
      dayButton.className = 'le-cal-day';
      dayButton.type = 'button';
      dayButton.textContent = String(cellDate.getDate());
      if (cellDate.getMonth() !== calendarMonth || cellDate.getFullYear() !== calendarYear) {
        dayButton.className += ' is-muted';
      }
      var dayKey = isoDay(cellDate);
      if (dayKey === todayKey) dayButton.className += ' is-today';
      if (dayKey === selectedDay) dayButton.className += ' is-selected';
      (function (button, value) {
        button.addEventListener('click', function (event) {
          event.stopPropagation();
          if (calendarTarget) calendarTarget.value = value;
          closeCalendar();
        });
      })(dayButton, dayKey);
      calendarGridNode.appendChild(dayButton);
    }
  }

  function renderMonths() {
    calendarChoiceNode.textContent = '';
    var now = new Date();
    var selectedValue = calendarTarget ? calendarTarget.value : '';
    for (var month = 0; month < 12; month++) {
      var monthButton = document.createElement('button');
      monthButton.className = 'le-cal-pick';
      monthButton.type = 'button';
      monthButton.textContent = (month + 1) + '月';
      if (calendarYear === now.getFullYear() && month === now.getMonth()) {
        monthButton.className += ' is-current';
      }
      if (selectedValue.slice(0, 7) === calendarYear + '-' + pad2(month + 1)) {
        monthButton.className += ' is-selected';
      }
      (function (targetMonth) {
        monthButton.addEventListener('click', function (event) {
          event.stopPropagation();
          calendarMonth = targetMonth;
          calendarMode = 'days';
          renderCalendar();
        });
      })(month);
      calendarChoiceNode.appendChild(monthButton);
    }
  }

  function renderYears() {
    calendarChoiceNode.textContent = '';
    var now = new Date();
    var selectedYear = calendarTarget ? Number(String(calendarTarget.value).split('-')[0]) : 0;
    for (var offset = 0; offset < 12; offset++) {
      var year = calendarRangeStart + offset;
      var yearButton = document.createElement('button');
      yearButton.className = 'le-cal-pick';
      yearButton.type = 'button';
      yearButton.textContent = year + '年';
      if (year === now.getFullYear()) yearButton.className += ' is-current';
      if (year === selectedYear) yearButton.className += ' is-selected';
      (function (targetYear) {
        yearButton.addEventListener('click', function (event) {
          event.stopPropagation();
          calendarYear = targetYear;
          calendarMode = 'months';
          renderCalendar();
        });
      })(year);
      calendarChoiceNode.appendChild(yearButton);
    }
  }

  function shiftCalendarMonth(delta) {
    var date = new Date(calendarYear, calendarMonth + delta, 1);
    calendarYear = date.getFullYear();
    calendarMonth = date.getMonth();
    renderCalendar();
  }

  function navigateCalendar(delta) {
    if (calendarMode === 'days') {
      shiftCalendarMonth(delta);
    } else if (calendarMode === 'months') {
      calendarYear += delta;
      renderCalendar();
    } else {
      calendarRangeStart += delta * 12;
      renderCalendar();
    }
  }

  function openCalendar(input) {
    if (!input || input.disabled) return;
    buildCalendar();
    if (!calendarOverlay) return;
    calendarTarget = input;
    var baseMillis = parseDayMillis(input.value);
    var date = baseMillis > 0 ? new Date(baseMillis) : new Date();
    calendarYear = date.getFullYear();
    calendarMonth = date.getMonth();
    calendarMode = 'days';
    renderCalendar();
    calendarOverlay.style.display = 'flex';
  }

  function closeCalendar() {
    if (calendarOverlay) calendarOverlay.style.display = 'none';
    if (calendarTarget) {
      try {
        calendarTarget.blur();
      } catch (e) {}
    }
    calendarTarget = null;
  }

  function ensureModal() {
    if (modalHost) return;
    var shadow = createShadowHost('__ledger-modal-host');
    modalHost = shadow.host;
    modalShadow = shadow.root;
    modalHost.style.position = 'fixed';
    modalHost.style.top = '0';
    modalHost.style.left = '0';
    modalHost.style.width = '100%';
    modalHost.style.height = '100%';
    modalHost.style.zIndex = '2147483647';
    modalHost.style.display = 'none';
    applyHostTheme(modalHost);

    var style = document.createElement('style');
    style.textContent = baseStyles();
    modalShadow.appendChild(style);

    var overlay = document.createElement('div');
    overlay.className = 'le-overlay';

    var card = document.createElement('div');
    card.className = 'le-card';

    titleNode = document.createElement('div');
    titleNode.className = 'le-title';
    card.appendChild(titleNode);

    var startRow = document.createElement('div');
    startRow.className = 'le-row';
    var startLabel = document.createElement('span');
    startLabel.className = 'le-label';
    startLabel.textContent = '起始日期';
    startInput = createDateInput();
    startRow.appendChild(startLabel);
    startRow.appendChild(startInput);
    card.appendChild(startRow);

    var endRow = document.createElement('div');
    endRow.className = 'le-row';
    var endLabel = document.createElement('span');
    endLabel.className = 'le-label';
    endLabel.textContent = '结束日期';
    endInput = createDateInput();
    endRow.appendChild(endLabel);
    endRow.appendChild(endInput);
    card.appendChild(endRow);

    var zeroRow = document.createElement('label');
    zeroRow.className = 'le-check';
    ignoreZeroInput = document.createElement('input');
    ignoreZeroInput.type = 'checkbox';
    var zeroLabel = document.createElement('span');
    zeroLabel.textContent = '忽略金额为 0 的交易';
    zeroRow.appendChild(ignoreZeroInput);
    zeroRow.appendChild(zeroLabel);
    card.appendChild(zeroRow);

    var refundRow = document.createElement('label');
    refundRow.className = 'le-check';
    ignoreRefundInput = document.createElement('input');
    ignoreRefundInput.type = 'checkbox';
    var refundLabel = document.createElement('span');
    refundLabel.textContent = '忽略已全额退款交易';
    refundRow.appendChild(ignoreRefundInput);
    refundRow.appendChild(refundLabel);
    card.appendChild(refundRow);

    statusNode = document.createElement('div');
    statusNode.className = 'le-status';
    statusNode.textContent = '选择区间后会从当前页面自动向下翻页抓取，抓到起始日期即停。';
    card.appendChild(statusNode);

    var actions = document.createElement('div');
    actions.className = 'le-actions';

    var closeButton = document.createElement('button');
    closeButton.className = 'le-btn le-btn-secondary';
    closeButton.type = 'button';
    closeButton.textContent = '关闭';
    closeButton.addEventListener('click', function () {
      sendUiEvent('close', {});
      closePanel();
    });
    actions.appendChild(closeButton);

    actionButton = document.createElement('button');
    actionButton.className = 'le-btn le-btn-primary';
    actionButton.type = 'button';
    actionButton.textContent = '开始导出';
    actionButton.addEventListener('click', function () {
      if (state.running) {
        sendUiEvent('stop', {});
        return;
      }
      var startValue = startInput.value;
      var endValue = endInput.value;
      if (!startValue || !endValue) {
        setStatus('请选择起止日期');
        return;
      }
      var from = parseDayMillis(startValue);
      var to = nextDayMillis(endValue);
      if (from <= 0 || to <= from) {
        setStatus('起始日期需要早于结束日期');
        return;
      }
      state.running = true;
      refreshRunningUi();
      setStatus('正在翻页抓取…');
      sendUiEvent('start', {
        fromMillis: from,
        toMillis: to,
        ignoreZeroAmount: !!(ignoreZeroInput && ignoreZeroInput.checked),
        ignoreRefunded: !!(ignoreRefundInput && ignoreRefundInput.checked)
      });
    });
    actions.appendChild(actionButton);
    card.appendChild(actions);

    overlay.appendChild(card);
    modalShadow.appendChild(overlay);
    document.body.appendChild(modalHost);
  }

  function refreshRunningUi() {
    if (!actionButton) return;
    actionButton.textContent = state.running ? '停止' : '开始导出';
    if (startInput) startInput.disabled = state.running;
    if (endInput) endInput.disabled = state.running;
    if (ignoreZeroInput) ignoreZeroInput.disabled = state.running;
    if (ignoreRefundInput) ignoreRefundInput.disabled = state.running;
    if (state.running) closeCalendar();
  }

  function setStatus(text) {
    state.status = text || '';
    if (statusNode) statusNode.textContent = state.status;
  }

  function openPanel() {
    ensureModal();
    if (titleNode) titleNode.textContent = state.title;
    if (!state.running) {
      if (startInput) startInput.value = defaultStartDay(state.defaultMonths);
      if (endInput) endInput.value = todayDay();
      setStatus('选择区间后会从当前页面自动向下翻页抓取，抓到起始日期即停。');
    } else {
      setStatus(state.status);
    }
    refreshRunningUi();
    modalHost.style.display = 'block';
  }

  function closePanel() {
    closeCalendar();
    if (modalHost) modalHost.style.display = 'none';
    state.running = false;
    refreshRunningUi();
  }

  function bootUi() {
    if (!document.body) {
      setTimeout(bootUi, 120);
      return;
    }
    detectTheme();
    ensureWechatEntry();
    if (window.__ledgerPush) {
      window.__ledgerPush({
        type: 'page',
        url: String(location.href),
        title: String(document.title || ''),
        text: String((document.body && document.body.innerText) || '').slice(0, 160)
      });
    }
  }

  window.__LedgerUi = {
    configure: function (config) {
      if (!config) return;
      if (config.defaultMonths) state.defaultMonths = config.defaultMonths;
      if (typeof config.includeBom === 'boolean') state.includeBom = config.includeBom;
      if (typeof config.guardLongNumbers === 'boolean') state.guardLongNumbers = config.guardLongNumbers;
      if (config.platform) state.platform = config.platform;
      if (config.title) state.title = config.title;
      if (titleNode && !state.running) titleNode.textContent = state.title;
    },
    setStatus: function (text) {
      setStatus(text);
    },
    setRunning: function (running) {
      state.running = !!running;
      refreshRunningUi();
    },
    open: function () {
      openPanel();
    },
    close: function () {
      closePanel();
    }
  };

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', bootUi, false);
  } else {
    bootUi();
  }
})();
"""

    private fun uiScript(platform: String): String =
        PAGE_UI_SCRIPT.replace(PLATFORM_TOKEN, platform)

    fun wechat(): String = """
(function () {
  window.__ledgerPush = window.__ledgerPush || function(item) {
    try {
      if (!window.__ledgerQueue) { window.__ledgerQueue = []; }
      window.__ledgerQueue.push(item);
      if (window.__ledgerQueue.length > 300) { window.__ledgerQueue.splice(0, window.__ledgerQueue.length - 300); }
    } catch (e) {}
  };
  if (window.__ledgerHooked) { return; }
  window.__ledgerHooked = true;
  function report(kind, url, text) {
    try {
      if (text && text.length > 24 && window.__ledgerPush) {
        window.__ledgerPush({ type: 'payload', source: kind, urlOrOp: String(url || ''), payload: String(text) });
      }
    } catch (e) {}
  }
  function interesting(url, text) {
    try {
      var head = (text || '').slice(0, 400);
      var sample = String(url || '') + head;
      if (/userroll|tenpay|billlist|bill_list/i.test(sample)) return true;
      return /"record"\s*:/.test(head);
    } catch (e) {
      return false;
    }
  }
  try {
    var originalOpen = XMLHttpRequest.prototype.open;
    XMLHttpRequest.prototype.open = function (method, url) {
      this.__ledgerUrl = url;
      return originalOpen.apply(this, arguments);
    };
    var originalSend = XMLHttpRequest.prototype.send;
    XMLHttpRequest.prototype.send = function () {
      var xhr = this;
      xhr.addEventListener('load', function () {
        try {
          var text = xhr.responseText;
          if (interesting(xhr.__ledgerUrl, text)) report('wechat_xhr', xhr.__ledgerUrl, text);
        } catch (e) {}
      });
      return originalSend.apply(this, arguments);
    };
  } catch (e) {}
  try {
    if (window.fetch) {
      var originalFetch = window.fetch;
      window.fetch = function (input) {
        var url = typeof input === 'string' ? input : ((input && input.url) || '');
        return originalFetch.apply(this, arguments).then(function (response) {
          try {
            response.clone().text().then(function (text) {
              if (interesting(url, text)) report('wechat_fetch', url, text);
            });
          } catch (e) {}
          return response;
        });
      };
    }
  } catch (e) {}
  $SCROLL_FUNCTION
})();
${uiScript("WECHAT")}
"""

    fun alipay(): String = """
(function () {
  window.__ledgerPush = window.__ledgerPush || function(item) {
    try {
      if (!window.__ledgerQueue) { window.__ledgerQueue = []; }
      window.__ledgerQueue.push(item);
      if (window.__ledgerQueue.length > 300) { window.__ledgerQueue.splice(0, window.__ledgerQueue.length - 300); }
    } catch (e) {}
  };
  if (window.__ledgerHooked) { return; }
  window.__ledgerHooked = true;
  function report(kind, operation, text) {
    try {
      if (text && text.length > 24 && window.__ledgerPush) {
        window.__ledgerPush({ type: 'payload', source: kind, urlOrOp: String(operation || ''), payload: String(text) });
      }
    } catch (e) {}
  }
  function interesting(url, text) {
    try {
      var head = (text || '').slice(0, 500);
      var sample = String(url || '') + head;
      return /bill|trade|consume|querybill|bizInNo|consumeFee|tradeNo|billList/i.test(sample) || /"record"\s*:/.test(head);
    } catch (e) {
      return false;
    }
  }
  try {
    var originalOpen = XMLHttpRequest.prototype.open;
    XMLHttpRequest.prototype.open = function (method, url) {
      this.__ledgerUrl = url;
      return originalOpen.apply(this, arguments);
    };
    var originalSend = XMLHttpRequest.prototype.send;
    XMLHttpRequest.prototype.send = function () {
      var xhr = this;
      xhr.addEventListener('load', function () {
        try {
          var text = xhr.responseText;
          if (interesting(xhr.__ledgerUrl, text)) report('alipay_xhr', xhr.__ledgerUrl, text);
        } catch (e) {}
      });
      return originalSend.apply(this, arguments);
    };
  } catch (e) {}
  try {
    if (window.fetch) {
      var originalFetch = window.fetch;
      window.fetch = function (input) {
        var url = typeof input === 'string' ? input : ((input && input.url) || '');
        return originalFetch.apply(this, arguments).then(function (response) {
          try {
            response.clone().text().then(function (text) {
              if (interesting(url, text)) report('alipay_fetch', url, text);
            });
          } catch (e) {}
          return response;
        });
      };
    }
  } catch (e) {}
  function wrapBridge() {
    var bridge = window.AlipayJSBridge;
    if (!bridge || bridge.__ledgerWrapped || typeof bridge.call !== 'function') return false;
    var originalCall = bridge.call;
    var wrapped = function (action, params, callback) {
      if (action !== 'rpc') return originalCall.call(bridge, action, params, callback);
      var operation = (params && params.operationType) || '';
      return originalCall.call(bridge, action, params, function (result) {
        try {
          if (/bill|trade|consume/i.test(operation)) {
            report('alipay_jsapi_rpc', operation, JSON.stringify(result));
          }
        } catch (e) {}
        if (typeof callback === 'function') return callback(result);
      });
    };
    wrapped.__ledgerWrapped = true;
    try {
      bridge.call = wrapped;
    } catch (e) {}
    return true;
  }
  var attempts = 0;
  var timer = setInterval(function () {
    attempts++;
    if (wrapBridge() || attempts > 80) clearInterval(timer);
  }, 250);
  $SCROLL_FUNCTION
})();
${uiScript("ALIPAY")}
"""
}
