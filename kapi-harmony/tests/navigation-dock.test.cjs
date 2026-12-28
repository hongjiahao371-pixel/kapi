const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const ts = require('typescript');

// Execute the production navigation methods, substituting only the UI host and clock.
const source = fs.readFileSync(path.join(__dirname, '../entry/src/main/ets/pages/Index.ets'), 'utf8');
function methods(first, next) {
  const start = source.indexOf('  ' + first);
  const end = source.indexOf('  ' + next, start);
  assert.ok(start > 0 && end > start, first);
  return source.slice(start, end);
}
const script = 'class Page {' + methods('private isTab(', 'private routeMotion(')
  + methods('navigate(page:string', 'onBackPress()') + '}; new Page()';
const code = ts.transpileModule(script, { compilerOptions: { target: ts.ScriptTarget.ES2021 } }).outputText;

function fixture() {
  const animations = [], timers = new Map();
  let serial = 0;
  class Scroller {
    y = 0;
    currentOffset() { return { yOffset: this.y }; }
    scrollTo(options) { this.y = options.yOffset; this.animated = options.animation; }
  }
  const page = vm.runInNewContext(code, {
    Scroller, curves: { cubicBezierCurve() {} },
    setTimeout(fn, ms) { timers.set(++serial, { fn, ms }); return serial; },
    clearTimeout(id) { timers.delete(id); }
  });
  Object.assign(page, {
    page: '账本', navigationToken: 0, quoteRevision: 0, dockTimer: -1, dockDelta: 0,
    dockHidden: false, sideDock: false, shortBookWindow: false, transitioning: false,
    captureAppForeground: true, reduceMotion: false, activeFamilyID: '', ledgerID: 'first',
    month: '2026-12', period: '月', edits: 0,
    begin() { this.edits++; this.navigate('记一笔'); },
    getUIContext: () => ({
      getFocusController: () => ({ clearFocus() {} }),
      animateTo(options, render) { animations.push(options.onFinish); render(); }
    }),
    reminderCommandChanged() {}, async maybeAutoReview() {}
  });
  return { page, animations, timers };
}

test('快速点页签只保留最后意图，过期的动画回调不会解锁下一次过渡', () => {
  const { page, animations, timers } = fixture();
  page.selectTab('统计');
  page.selectTab('账本');
  page.selectTab('设置');
  page.newFromDock();
  assert.equal(page.edits, 0);
  assert.equal(page.page, '统计');
  animations[0]();
  assert.equal(page.page, '设置');
  assert.equal(animations.length, 2);
  timers.get(1).fn();
  assert.equal(page.transitioning, true);
  timers.get(2).fn(); // fallback if the system skipped onFinish
  assert.equal(page.transitioning, false);
  animations[1]();
  page.newFromDock();
  page.newFromDock();
  assert.equal(page.edits, 1);
  assert.equal(page.editReturn, '设置');
});

test('Dock 在反向滚动和停留后恢复，侧栏及减少动画模式不自动收起', () => {
  const { page, timers } = fixture();
  page.moveDock(20);
  assert.equal(page.dockHidden, false);
  page.moveDock(20);
  assert.equal(page.dockHidden, true);
  page.moveDock(-16);
  assert.equal(page.dockHidden, false);
  assert.equal(timers.size, 0);
  page.moveDock(45);
  page.moveDock(6);
  assert.equal(timers.size, 1);
  const timer = timers.get(page.dockTimer);
  assert.equal(timer.ms, 1100);
  timer.fn();
  assert.equal(page.dockHidden, false);
  for (const flag of ['sideDock', 'reduceMotion', 'transitioning']) {
    page[flag] = true;
    page.moveDock(100);
    assert.equal(page.dockHidden, false);
    page[flag] = false;
  }
});

test('滚动位置按页签保留，账本、家庭、日期和窗口变更时重置，重按回顶尊重减少动画', () => {
  for (const [key, value] of Object.entries({
    ledgerID: 'second', activeFamilyID: 'family', month: '2027-01',
    period: '年', sideDock: true, shortBookWindow: true
  })) {
    const { page } = fixture();
    page.reduceMotion = true;
    page.tabScroll[0].y = 187;
    page.selectTab('统计');
    page.tabScroll[1].y = 42;
    page.selectTab('设置');
    assert.deepEqual([...page.offsets], [187, 42, 0]);
    page.tabScroll[2].y = 335;
    page.selectTab('设置');
    assert.equal(page.tabScroll[2].y, 0);
    assert.equal(page.tabScroll[2].animated, false);
    page[key] = value;
    page.selectTab('账本');
    assert.deepEqual([...page.offsets], [0, 0, 0], key);
  }
});

test('受锁、忙碌或退到后台时不响应页签及新增，未执行的切页也受保护', () => {
  for (const guard of [{privacyBlocked: true}, {busy: true}, {captureAppForeground: false}]) {
    const { page, animations } = fixture();
    page.selectTab('统计');
    page.selectTab('设置');
    Object.assign(page, guard);
    animations[0]();
    page.newFromDock();
    page.selectTab('账本');
    assert.equal(page.edits, 0);
    assert.equal(page.page, '统计');
    assert.equal(animations.length, 1);
  }
});
