/*! zlite v1.0.0 | 纯 JS 类 Vue 开发框架（开发版） | 2026-12-24 */
!function(g,f){"object"==typeof module&&module.exports?module.exports=f():(g.Zlite=f(),g.SimpleVue=g.Zlite)}(typeof globalThis!=="undefined"?globalThis:this,function(){const __exports=(function () {
const __registry = new Map();
function __mod(key) {
  const m = __registry.get(key);
  if (!m) throw new Error('Zlite: missing module ' + key);
  return m;
}
__registry.set("face/core/utils.js", (() => {
'use strict';
const __e = {};
const _toString = Object.prototype.toString;
const isObject = o => o !== null && typeof o === 'object';
const isPlainObject = o => _toString.call(o) === '[object Object]';
const isFunction = f => typeof f === 'function';
const hasOwn = (o, k) => Object.prototype.hasOwnProperty.call(o, k);
const noop = () => {};
let _uid = 0;
const nextUid = () => `sv-${_uid++}`;
const toArray = (l, s = 0) => Array.from(l).slice(s);
const remove = (arr, i) => { const k = arr.indexOf(i); if (k > -1) arr.splice(k, 1); };
const def = (o, k, v, e = false) => Object.defineProperty(o, k, { value: v, enumerable: e, writable: true, configurable: true });
const camelize = s => s.replace(/-(\w)/g, (_, c) => c ? c.toUpperCase() : '');


const escapeHtml = s => s == null ? '' : String(s).replace(/[&<>"']/g, m => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[m]));

function evalExpr(expr, vm) {
    try { return new Function('vm', `with(vm){return (${expr});}`).call(vm, vm); }
    catch (e) { return undefined; }
}

function splitArgs(str) {
    const args = []; let depth = 0, cur = '', inStr = false, ch = '';
    for (let i = 0; i < str.length; i++) {
        const c = str[i];
        if (inStr) { cur += c; if (c === ch && str[i - 1] !== '\\') inStr = false; continue; }
        if (c === '"' || c === "'") { inStr = true; ch = c; cur += c; continue; }
        if (c === '(' || c === '[' || c === '{') { depth++; cur += c; continue; }
        if (c === ')' || c === ']' || c === '}') { depth--; cur += c; continue; }
        if (c === ',' && depth === 0) { args.push(cur.trim()); cur = ''; continue; }
        cur += c;
    }
    if (cur.trim()) args.push(cur.trim());
    return args;
}









function createRootElement(template, dataV) {
    const wrap = document.createElement('div');
    wrap.__zl_root_wrap = true;
    wrap.innerHTML = String(template == null ? '' : template).trim();
    const children = Array.from(wrap.children);
    if (children.length === 1) {
        const el = children[0];
        if (dataV) el.setAttribute('data-v', dataV);
        return el;
    }
    if (children.length === 0) {
        const el = document.createElement('div');
        if (dataV) el.setAttribute('data-v', dataV);
        return el;
    }
    
    if (dataV) wrap.setAttribute('data-v', dataV);
    return wrap;
}
__e.isObject = isObject;
__e.isPlainObject = isPlainObject;
__e.isFunction = isFunction;
__e.hasOwn = hasOwn;
__e.noop = noop;
__e.nextUid = nextUid;
__e.toArray = toArray;
__e.remove = remove;
__e.def = def;
__e.camelize = camelize;
__e.escapeHtml = escapeHtml;
__e.evalExpr = evalExpr;
__e.splitArgs = splitArgs;
__e.createRootElement = createRootElement;
return __e;
})());

__registry.set("face/core/Dep.js", (() => {
'use strict';
const __e = {};
let _depId = 0;
class Dep {
    constructor() { this.id = _depId++; this.subs = []; }
    addSub(s) { this.subs.push(s); }
    removeSub(s) { const i = this.subs.indexOf(s); if (i > -1) this.subs.splice(i, 1); }
    depend() { if (Dep.target) Dep.target.addDep(this); }
    notify() { const subs = this.subs.slice(); subs.forEach(s => s.update()); }
}
Dep.target = null;
const _stack = [];
function pushTarget(w) { _stack.push(w); Dep.target = w; }
function popTarget() { _stack.pop(); Dep.target = _stack[_stack.length - 1]; }
__e.Dep = Dep;
__e.pushTarget = pushTarget;
__e.popTarget = popTarget;
return __e;
})());

__registry.set("face/core/Observer.js", (() => {
'use strict';
const __e = {};
const { isObject, isPlainObject, hasOwn, def } = __mod("face/core/utils.js");
const { Dep } = __mod("face/core/Dep.js");

const arrayProto = Array.prototype;
const arrayMethods = Object.create(arrayProto);
['push', 'pop', 'shift', 'unshift', 'splice', 'sort', 'reverse'].forEach(m => {
    const orig = arrayProto[m];
    def(arrayMethods, m, function (...args) {
        const result = orig.apply(this, args);
        const ob = this.__ob__;
        let inserted;
        if (m === 'push' || m === 'unshift') inserted = args;
        else if (m === 'splice') inserted = args.slice(2);
        if (inserted) ob.observeArray(inserted);
        ob.dep.notify();
        return result;
    });
});

class Observer {
    constructor(value) {
        this.value = value;
        this.dep = new Dep();
        def(value, '__ob__', this);
        if (Array.isArray(value)) { Object.setPrototypeOf(value, arrayMethods); this.observeArray(value); }
        else this.walk(value);
    }
    walk(obj) { Object.keys(obj).forEach(k => defineReactive(obj, k)); }
    observeArray(items) { items.forEach(i => observe(i)); }
}
function observe(v) {
    if (!isObject(v)) return;
    if (hasOwn(v, '__ob__') && v.__ob__ instanceof Observer) return v.__ob__;
    if ((Array.isArray(v) || isPlainObject(v)) && Object.isExtensible(v)) return new Observer(v);
}
function defineReactive(obj, key, val, shallow) {
    const dep = new Dep();
    const desc = Object.getOwnPropertyDescriptor(obj, key);
    if (desc && desc.configurable === false) return;
    const getter = desc && desc.get, setter = desc && desc.set;
    if ((!getter || setter) && arguments.length === 2) val = obj[key];
    let childOb = !shallow && observe(val);
    Object.defineProperty(obj, key, {
        enumerable: true, configurable: true,
        get() {
            const v = getter ? getter.call(obj) : val;
            if (Dep.target) {
                dep.depend();
                if (childOb) { childOb.dep.depend(); if (Array.isArray(v)) v.forEach(e => e && e.__ob__ && e.__ob__.dep.depend()); }
            }
            return v;
        },
        set(nv) {
            const v = getter ? getter.call(obj) : val;
            if (nv === v || (nv !== nv && v !== v)) return;
            if (getter && !setter) return;
            if (setter) setter.call(obj, nv); else val = nv;
            childOb = !shallow && observe(nv);
            dep.notify();
        }
    });
}
function set(target, key, val) {
    if (Array.isArray(target) && !isNaN(parseInt(key))) { target.length = Math.max(target.length, key); target.splice(key, 1, val); return val; }
    if (key in target && !(key in Object.prototype)) { target[key] = val; return val; }
    const ob = target.__ob__;
    if (!ob) { target[key] = val; return val; }
    defineReactive(ob.value, key, val); ob.dep.notify(); return val;
}
function del(target, key) {
    if (Array.isArray(target)) { target.splice(key, 1); return; }
    const ob = target.__ob__;
    if (!hasOwn(target, key)) return;
    delete target[key]; if (ob) ob.dep.notify();
}
__e.arrayMethods = arrayMethods;
__e.Observer = Observer;
__e.observe = observe;
__e.defineReactive = defineReactive;
__e.set = set;
__e.del = del;
return __e;
})());

__registry.set("face/core/Scheduler.js", (() => {
'use strict';
const __e = {};
const callbacks = [];
let pending = false;
function flush() {
    pending = false;
    const copies = callbacks.slice(0);
    callbacks.length = 0;
    copies.forEach(cb => { try { cb(); } catch (e) { console.error(e); } });
}
function nextTick(cb, ctx) {
    let _resolve;
    callbacks.push(() => { if (cb) cb.call(ctx); else if (_resolve) _resolve(ctx); });
    if (!pending) { pending = true; Promise.resolve().then(flush); }
    if (!cb) return new Promise(r => { _resolve = r; });
}
const queue = [];
const queued = new Set();
let flushing = false, waiting = false;
function queueWatcher(w) {
    if (queued.has(w.id)) return;
    queued.add(w.id);
    if (!flushing) queue.push(w);
    else { let i = queue.length - 1; while (i > 0 && queue[i].id > w.id) i--; queue.splice(i + 1, 0, w); }
    if (!waiting) { waiting = true; nextTick(flushQueue); }
}
function flushQueue() {
    flushing = true;
    queue.sort((a, b) => a.id - b.id);
    for (let i = 0; i < queue.length; i++) {
        const w = queue[i]; queued.delete(w.id);
        try { w.run(); } catch (e) { console.error(e); }
    }
    queue.length = 0; flushing = false; waiting = false;
}
__e.nextTick = nextTick;
__e.queueWatcher = queueWatcher;
return __e;
})());

__registry.set("face/core/Watcher.js", (() => {
'use strict';
const __e = {};
const { Dep, pushTarget, popTarget } = __mod("face/core/Dep.js");
const { queueWatcher } = __mod("face/core/Scheduler.js");
const { isObject, remove } = __mod("face/core/utils.js");


const SIMPLE_PATH_RE = /^[A-Za-z_$][\w$]*(?:\.[A-Za-z_$][\w$]*)*$/;

let _wid = 0;
class Watcher {
    constructor(vm, expOrFn, cb, options = {}) {
        this.vm = vm;
        this.deep = !!options.deep;
        this.lazy = !!options.lazy;
        this.user = !!options.user;
        this.sync = !!options.sync;
        this.dirty = this.lazy;
        this.id = ++_wid;
        this.cb = cb;
        this.deps = []; this.newDeps = [];
        this.depIds = new Set(); this.newDepIds = new Set();
        
        this.dep = new Dep();

        if (typeof expOrFn === 'function') {
            this.getter = expOrFn;
        } else if (typeof expOrFn === 'string') {
            const expr = expOrFn.trim();

            if (SIMPLE_PATH_RE.test(expr)) {
                
                const segs = expr.split('.');
                this.getter = function (obj) {
                    let o = obj;
                    for (let i = 0; i < segs.length; i++) {
                        if (!o) return;
                        o = o[segs[i]];
                    }
                    return o;
                };
            } else {
                
                let compiled = null;
                try {
                    compiled = new Function('vm', 'with(vm){return (' + expr + ');}');
                } catch (e) {
                    console.warn('[Watcher] 表达式编译失败:', expr, e);
                }
                if (compiled) {
                    this.getter = function (obj) {
                        try { return compiled.call(obj, obj); }
                        catch (e) { return undefined; }
                    };
                } else {
                    this.getter = function () { return undefined; };
                }
            }
        } else {
            this.getter = () => undefined;
        }

        this.value = this.lazy ? undefined : this.get();
    }

    get() {
        pushTarget(this);
        let v;
        try { v = this.getter.call(this.vm, this.vm); }
        catch (e) { console.warn('[Watcher] error:', e); }
        finally { if (this.deep) traverse(v); popTarget(); this.cleanupDeps(); }
        return v;
    }

    addDep(dep) {
        const id = dep.id;
        if (!this.newDepIds.has(id)) {
            this.newDepIds.add(id); this.newDeps.push(dep);
            if (!this.depIds.has(id)) dep.addSub(this);
        }
    }

    cleanupDeps() {
        let i = this.deps.length;
        while (i--) { const d = this.deps[i]; if (!this.newDepIds.has(d.id)) d.removeSub(this); }
        let t = this.depIds; this.depIds = this.newDepIds; this.newDepIds = t; this.newDepIds.clear();
        t = this.deps; this.deps = this.newDeps; this.newDeps = t; this.newDeps.length = 0;
    }

    update() {
        if (this.lazy) {
            
            
            
            
            this.dirty = true;
            this.dep.notify();
        }
        else if (this.sync) this.run();
        else queueWatcher(this);
    }

    run() {
        if (this.lazy) return;
        const v = this.get();
        if (v !== this.value || isObject(v) || this.deep) {
            const old = this.value; this.value = v;
            try { this.cb.call(this.vm, v, old); } catch (e) { console.error('[Watcher] cb', e); }
        }
    }

    evaluate() { this.value = this.get(); this.dirty = false; }

    depend() {
        
        
        if (Dep.target) this.dep.depend();
        let i = this.deps.length; while (i--) this.deps[i].depend();
    }

    teardown() {
        let i = this.deps.length;
        while (i--) this.deps[i].removeSub(this);
        if (this.vm._watchers) remove(this.vm._watchers, this);
    }
}

function traverse(val) { _t(val, new Set()); }
function _t(val, seen) {
    if (!isObject(val) || Object.isFrozen(val) || val instanceof Node) return;
    if (val.__ob__) { const id = val.__ob__.dep.id; if (seen.has(id)) return; seen.add(id); }
    if (Array.isArray(val)) val.forEach(v => _t(v, seen));
    else Object.keys(val).forEach(k => _t(val[k], seen));
}
__e.Watcher = Watcher;
return __e;
})());

__registry.set("face/shared/compile.js", (() => {
'use strict';
const __e = {};
const { evalExpr, splitArgs } = __mod("face/core/utils.js");





function parseMethodCall(expr) {
    const m = String(expr || '').match(/^([A-Za-z_$][\w$]*)(?:\((.*)\))?$/);
    if (!m) return null;
    const name = m[1];
    const rawArgs = m[2] ? m[2].trim() : '';
    const argList = rawArgs ? splitArgs(rawArgs) : null;
    return { name, argList };
}








function resolveArgValues(argList, vm, event) {
    if (!argList) return null;
    return argList.map(a => {
        if (a === '$event') return event;
        if (/^['"].*['"]$/.test(a)) return a.slice(1, -1);
        if (/^-?\d+(\.\d+)?$/.test(a)) return Number(a);
        if (a === 'true') return true;
        if (a === 'false') return false;
        if (a === 'null') return null;
        return evalExpr(a, vm);
    });
}
__e.parseMethodCall = parseMethodCall;
__e.resolveArgValues = resolveArgValues;
return __e;
})());

__registry.set("face/core/Compiler.js", (() => {
'use strict';
const __e = {};
const { Watcher } = __mod("face/core/Watcher.js");
const { evalExpr, splitArgs, toArray, createRootElement } = __mod("face/core/utils.js");
const { parseMethodCall, resolveArgValues } = __mod("face/shared/compile.js");

const INTERP = /\{\{(.+?)\}\}/g;







function contentChildren(node) {
    if (!node) return [];
    if (node.tagName && node.tagName.toLowerCase() === 'template' && node.content) {
        return Array.from(node.content.childNodes);
    }
    return Array.from(node.childNodes);
}

class Compiler {
    constructor(vm, el, opts = {}) {
        this.vm = vm;
        this.skipSlot = opts.skipSlot;
        if (!vm.$refs) vm.$refs = {};
        this.compile(el);
    }

    compile(node) {
        if (node.nodeType === 1) this.compileElement(node);
        else if (node.nodeType === 3) this.compileText(node);
    }

    compileElement(node) {
        
        
        
        if (node.__vif_handled) return;

        
        if (node.tagName && node.tagName.toLowerCase() === 'slot') {
            this.renderSlot(node);
            return;
        }

        
        if (node.hasAttribute('v-for')) {
            this.bindFor(node);
            return;
        }

        
        if (node.hasAttribute('v-if')) {
            this.bindIf(node);
            return;
        }
        if (node.hasAttribute('v-else-if') || node.hasAttribute('v-else')) {
            return;
        }

        
        if (this.vm._resolveComponent) {
            const def = this.vm._resolveComponent(node.tagName.toLowerCase());
            if (def) {
                this.mountChildComponent(node, def);
                return;
            }
        }

        
        if (node.hasAttribute('v-cloak')) node.removeAttribute('v-cloak');

        const ref = node.getAttribute('ref');
        if (ref) {
            this.vm.$refs[ref] = node;
            node.removeAttribute('ref');
        }

        if (node.hasAttribute('v-html')) {
            const e = node.getAttribute('v-html');
            node.removeAttribute('v-html');
            const u = () => {
                const v = evalExpr(e, this.vm);
                if (v != null) node.innerHTML = v;
            };
            u();
            new Watcher(this.vm, e, u);
        }

        if (node.hasAttribute('v-text')) {
            const e = node.getAttribute('v-text');
            node.removeAttribute('v-text');
            const u = () => {
                node.textContent = evalExpr(e, this.vm) ?? '';
            };
            u();
            new Watcher(this.vm, e, u);
        }

        if (node.hasAttribute('v-show')) {
            const e = node.getAttribute('v-show');
            node.removeAttribute('v-show');
            const u = () => {
                node.style.display = evalExpr(e, this.vm) ? '' : 'none';
            };
            u();
            new Watcher(this.vm, e, u);
        }

        
        const once = node.hasAttribute('v-once');
        if (once) node.removeAttribute('v-once');

        if (!once) toArray(node.attributes).forEach(a => this.bindAttribute(node, a));

        
        if (!once) toArray(node.childNodes).forEach(c => this.compile(c));
    }

    



    
    _compileDetached(node, scope) {
        
        if (node && node.__vif_handled) {
            node.__vif_handled = false;
        }
        const wrap = document.createElement('div');
        wrap.appendChild(node);
        if (scope) new Compiler(scope, node);
        else this.compile(node);
        
        let result = wrap.firstElementChild || node.__compiledEl || node;
        
        if (result && !result.parentNode) {
            wrap.appendChild(result);
        }
        return result;
    }

    
    _compileDetachedAll(node, scope) {
        const wrap = document.createElement('div');
        wrap.appendChild(node);
        if (scope) new Compiler(scope, wrap);
        else this.compile(node);
        return Array.from(wrap.childNodes);
    }

    


    renderSlot(slotNode) {
        const name = slotNode.getAttribute('name') || 'default';
        const scopedSlots = this.vm.$scopedSlots || {};
        const plainSlots = this.vm.$slots || {};

        const slotProps = {};
        toArray(slotNode.attributes).forEach(attr => {
            const n = attr.name;
            if (n.startsWith(':') || n.startsWith('v-bind:')) {
                const key = n.startsWith(':') ? n.slice(1) : n.slice(7);
                slotProps[key] = evalExpr(attr.value, this.vm);
            } else if (!n.startsWith('v-') && n !== 'name') {
                slotProps[n] = attr.value === '' ? true : attr.value;
            }
        });

        const grab = () => {
            let r = null;
            if (typeof scopedSlots[name] === 'function') r = scopedSlots[name](slotProps);
            else if (typeof plainSlots[name] === 'function') r = plainSlots[name]();
            if (!r) return null;
            if (r instanceof DocumentFragment) return Array.from(r.childNodes);
            if (r instanceof Node) return [r];
            if (Array.isArray(r)) return r;
            return null;
        };

        const parent = slotNode.parentNode;
        if (!parent) {
            console.warn('[Compiler] renderSlot: slot has no parentNode, skip.');
            return;
        }
        const nodes = grab();

        if (nodes && nodes.length > 0) {
            nodes.forEach(n => parent.insertBefore(n, slotNode));
            parent.removeChild(slotNode);
            return;
        }

        
        const frag = document.createDocumentFragment();
        const inserted = [];
        toArray(slotNode.childNodes).forEach(c => {
            inserted.push(c);
            frag.appendChild(c);
        });
        parent.replaceChild(frag, slotNode);
        inserted.forEach(c => {
            if (c.nodeType === 1) toArray(c.attributes).forEach(a => this.bindAttribute(c, a));
            this.compile(c);
        });
    }

    


    bindAttribute(node, attr) {
        const n = attr.name, v = attr.value;

        if (n.startsWith('@') || n.startsWith('v-on:')) {
            const evt = n.startsWith('@') ? n.slice(1) : n.slice(5);
            this.bindEvent(node, evt, v);
            node.removeAttribute(n);
        } else if (n.startsWith(':') || n.startsWith('v-bind:')) {
            const prop = n.startsWith(':') ? n.slice(1) : n.slice(7);
            this.bindProp(node, prop, v);
            node.removeAttribute(n);
        } else if (n === 'v-model') {
            this.bindModel(node, v);
            node.removeAttribute(n);
        }
    }

    


    compileText(node) {
        const t = node.textContent;
        if (!t || t.indexOf('{{') === -1) return;

        const parts = [];
        let last = 0, m;
        INTERP.lastIndex = 0;
        while ((m = INTERP.exec(t)) !== null) {
            if (m.index > last) parts.push({ type: 'text', value: t.slice(last, m.index) });
            parts.push({ type: 'expr', value: m[1].trim() });
            last = m.index + m[0].length;
        }
        if (last < t.length) parts.push({ type: 'text', value: t.slice(last) });

        const upd = () => {
            let s = '';
            parts.forEach(p => {
                if (p.type === 'text') s += p.value;
                else {
                    const v = evalExpr(p.value, this.vm);
                    s += v == null ? '' : String(v);
                }
            });
            node.textContent = s;
        };
        upd();
        parts.forEach(p => {
            if (p.type === 'expr') new Watcher(this.vm, p.value, upd);
        });
    }

    


    bindEvent(node, evtFull, expr) {
        const mods = evtFull.split('.');
        const evt = mods.shift();

        const parsed = parseMethodCall(expr);
        if (!parsed) return;
        const { name: methodName, argList } = parsed;

        const listener = (e) => {
            if (mods.includes('stop')) e.stopPropagation();
            if (mods.includes('prevent')) e.preventDefault();
            if (mods.includes('self') && e.target !== node) return;

            let ctx = this.vm;
            while (ctx && !ctx.$options) ctx = Object.getPrototypeOf(ctx);
            if (!ctx) ctx = this.vm;

            const fn = ctx[methodName] || (ctx.$methods && ctx.$methods[methodName]);
            if (typeof fn !== 'function') return;

            if (!argList) {
                fn.call(ctx, e);
                return;
            }
            const args = resolveArgValues(argList, this.vm, e);
            try {
                fn.apply(ctx, args);
            } catch (err) {
                console.error(err);
            }
        };
        node.addEventListener(evt, listener);
    }

    


    bindProp(node, prop, expr) {
        if (prop === 'class' || prop === 'className') {
            const staticCls = node.getAttribute('class') || '';
            node.removeAttribute('class');
            const u = () => {
                const v = evalExpr(expr, this.vm);
                let dyn = '';
                if (typeof v === 'string') dyn = v;
                else if (v === true) dyn = 'active';
                else if (v && typeof v === 'object' && !Array.isArray(v)) {
                    dyn = Object.keys(v).filter(k => v[k]).join(' ');
                } else if (Array.isArray(v)) {
                    dyn = v.filter(Boolean).join(' ');
                }
                node.className = (staticCls + ' ' + dyn).trim();
            };
            u();
            new Watcher(this.vm, expr, u);
            return;
        }

        if (prop === 'style') {
            const u = () => {
                const v = evalExpr(expr, this.vm);
                if (!v) { node.style.cssText = ''; return; }
                if (typeof v === 'string') { node.style.cssText = v; return; }
                Object.keys(v).forEach(k => {
                    const sk = k.replace(/-([a-z])/g, (_, c) => c.toUpperCase());
                    try { node.style[sk] = v[k] == null ? '' : v[k]; } catch (e) {}
                });
            };
            u();
            new Watcher(this.vm, expr, u);
            return;
        }

        if (prop === 'ref') {
            const u = () => {
                const v = evalExpr(expr, this.vm);
                if (v != null && v !== '') {
                    this.vm.$refs[v] = node;
                    node.setAttribute('ref', v);
                }
            };
            u();
            return;
        }

        const u = () => {
            const v = evalExpr(expr, this.vm);
            if (prop === 'value' && /^(INPUT|TEXTAREA|SELECT)$/.test(node.tagName)) {
                const s = v == null ? '' : String(v);
                if (node.value !== s) node.value = s;
                return;
            }
            if (v === false || v == null) node.removeAttribute(prop);
            else if (v === true) node.setAttribute(prop, '');
            else node.setAttribute(prop, String(v));
        };
        u();
        new Watcher(this.vm, expr, u);
    }

    


    bindModel(node, expr) {
        const update = () => {
            const v = evalExpr(expr, this.vm);
            if (node.type === 'checkbox') {
                if (Array.isArray(v)) node.checked = v.indexOf(node.value) > -1;
                else node.checked = !!v;
                return;
            }
            if (node.type === 'radio') {
                node.checked = String(v) === String(node.value);
                return;
            }
            if (node.value !== undefined) {
                const s = v == null ? '' : String(v);
                if (node.value !== s) node.value = s;
            }
        };
        update();
        new Watcher(this.vm, expr, update);

        const evt = node.tagName === 'SELECT'
            ? 'change'
            : (node.type === 'checkbox' || node.type === 'radio' ? 'change' : 'input');

        node.addEventListener(evt, e => {
            let v;
            if (node.type === 'checkbox') {
                const cur = evalExpr(expr, this.vm);
                if (Array.isArray(cur)) {
                    const arr = cur.slice();
                    if (e.target.checked) arr.push(node.value);
                    else { const i = arr.indexOf(node.value); if (i >= 0) arr.splice(i, 1); }
                    v = arr;
                } else v = e.target.checked;
            } else if (node.type === 'radio') {
                v = e.target.value;
            } else if (node.type === 'number') {
                v = e.target.value === '' ? null : Number(e.target.value);
            } else {
                v = e.target.value;
            }
            this.setModel(expr, v);
        });
    }

    setModel(expr, value) {
        const path = expr.trim().replace(/\[(\d+)\]/g, '.$1').replace(/^\./, '');
        const keys = path.split('.').filter(Boolean);
        let target = this.vm;
        for (let i = 0; i < keys.length - 1; i++) {
            if (target[keys[i]] == null) target[keys[i]] = {};
            target = target[keys[i]];
        }
        if (target) target[keys[keys.length - 1]] = value;
    }

    


    bindIf(node) {
        const parent = node.parentNode;
        if (!parent) {
            console.warn('[Compiler] v-if: node has no parentNode, skip.',
                node.nodeType === 1 ? node.outerHTML.substring(0, 200) : '');
            return;
        }
        
        
        if (parent.__zl_root_wrap && !parent.parentNode) {
            node.__vif_root_parent = parent;
        }
        const ph = document.createComment('v-if');
        parent.insertBefore(ph, node);

        const branches = [];
        let cur = node;
        branches.push({ node: cur, cond: cur.getAttribute('v-if') });
        cur.removeAttribute('v-if');
        let sib = cur.nextElementSibling;
        while (sib) {
            if (sib.hasAttribute('v-else-if')) {
                branches.push({ node: sib, cond: sib.getAttribute('v-else-if') });
                sib.removeAttribute('v-else-if');
                
                
                
                sib.__vif_handled = true;
                sib = sib.nextElementSibling;
            } else if (sib.hasAttribute('v-else')) {
                branches.push({ node: sib, cond: null });
                sib.removeAttribute('v-else');
                sib.__vif_handled = true;   
                break;
            } else {
                break;
            }
        }

        const compiled = new Set();
        let activeNode = null;

        const update = () => {
            let chosen = null;
            for (const b of branches) {
                if (b.cond === null) { chosen = b; break; }
                if (evalExpr(b.cond, this.vm)) { chosen = b; break; }
            }

            if (!chosen) {
                if (activeNode && activeNode.parentNode) activeNode.parentNode.removeChild(activeNode);
                activeNode = null;
                return;
            }

            if (!activeNode || activeNode.__vif_source !== chosen) {
                if (activeNode && activeNode.parentNode) activeNode.parentNode.removeChild(activeNode);

                let nodeToInsert = chosen.node;
                if (!compiled.has(chosen)) {
                    compiled.add(chosen);
                    nodeToInsert = this._compileDetached(nodeToInsert);
                    chosen.compiledNode = nodeToInsert;
                } else {
                    nodeToInsert = chosen.compiledNode || chosen.node;
                }

                nodeToInsert.__vif_source = chosen;
                
                
                
                
                
                if (ph.parentNode === parent) {
                    parent.insertBefore(nodeToInsert, ph.nextSibling);
                }
                activeNode = nodeToInsert;
            }
        };

        branches.forEach(b => {
            if (b.node.parentNode === parent) parent.removeChild(b.node);
        });

        update();
        branches.forEach(b => {
            if (b.cond) new Watcher(this.vm, b.cond, update);
        });
    }

    


    bindFor(node) {
        const expr = node.getAttribute('v-for');
        node.removeAttribute('v-for');
        const parsed = this.parseFor(expr);
        if (!parsed) return;

        const parent = node.parentNode;
        if (!parent) {
            console.warn('[Compiler] v-for: node has no parentNode, skip.',
                node.nodeType === 1 ? node.outerHTML.substring(0, 200) : '');
            return;
        }
        
        
        const isTemplate = node.tagName && node.tagName.toLowerCase() === 'template';
        const template = isTemplate ? (() => {
            const holder = document.createElement('div');
            const content = node.content ? Array.from(node.content.childNodes) : Array.from(node.childNodes);
            content.forEach(c => holder.appendChild(c.cloneNode(true)));
            return holder;
        })() : node.cloneNode(true);
        parent.removeChild(node);

        const ph = document.createComment('v-for');
        parent.appendChild(ph);

        const cache = new Map();

        const render = () => {
            const list = evalExpr(parsed.source, this.vm) || [];
            const items = toArray(list);

            const newSet = new Set();
            const newEls = [];

            items.forEach((item, idx) => {
                const keyVal = item && item.id != null ? item.id : idx;
                const key = parsed.alias + '::' + idx + '::' + keyVal;
                newSet.add(key);

                let entry = cache.get(key);
                let els;

                if (entry && entry.els) {
                    entry.scope[parsed.alias] = item;
                    if (parsed.index) entry.scope[parsed.index] = idx;
                    els = entry.els;
                } else {
                    const scope = this.createScope(parsed, item, idx);
                    if (isTemplate) {
                        const wrap = document.createElement('div');
                        Array.from(template.cloneNode(true).childNodes).forEach(c => wrap.appendChild(c));
                        new Compiler(scope, wrap);
                        els = Array.from(wrap.childNodes);
                    } else {
                        els = [this._compileDetached(template.cloneNode(true), scope)];
                    }
                    entry = { els, scope };
                    cache.set(key, entry);
                }
                newEls.push(els);
            });

            cache.forEach((entry, k) => {
                if (!newSet.has(k)) {
                    entry.els.forEach(e => { if (e.parentNode) e.parentNode.removeChild(e); });
                    cache.delete(k);
                }
            });

            newEls.forEach(els => {
                const frag = document.createDocumentFragment();
                els.forEach(e => frag.appendChild(e));
                parent.insertBefore(frag, ph);
            });
        };

        render();
        new Watcher(this.vm, parsed.source, render);
    }

    parseFor(exp) {
        const m = exp.match(/^\s*(\(([^)]+)\)|[^\s]+)\s+(?:in|of)\s+(.+?)\s*$/);
        if (!m) return null;
        const vars = m[2] ? m[2].split(',').map(s => s.trim()).filter(Boolean) : [m[1].trim()];
        return { alias: vars[0], index: vars[1], source: m[3].trim() };
    }

    createScope(parsed, item, idx) {
        const data = {};
        data[parsed.alias] = item;
        if (parsed.index) data[parsed.index] = idx;

        const scope = Object.create(this.vm);
        Object.defineProperty(scope, '$data', {
            value: data, writable: true, configurable: true
        });
        Object.keys(data).forEach(k => {
            Object.defineProperty(scope, k, {
                get: () => data[k],
                set: v => { data[k] = v; },
                enumerable: true, configurable: true
            });
        });
        return scope;
    }

    compileWithScope(el, scope) {
        new Compiler(scope, el);
    }

    



    applyShellDirectives(el, dirs, parentVm) {
        dirs.show.forEach(expr => {
            const u = () => { el.style.display = evalExpr(expr, parentVm) ? '' : 'none'; };
            u(); new Watcher(parentVm, expr, u);
        });
        dirs.style.forEach(expr => {
            const u = () => {
                const v = evalExpr(expr, parentVm);
                if (!v) { el.style.cssText = ''; return; }
                if (typeof v === 'string') { el.style.cssText = v; return; }
                Object.keys(v).forEach(k => {
                    const sk = k.replace(/-([a-z])/g, (_, c) => c.toUpperCase());
                    try { el.style[sk] = v[k] == null ? '' : v[k]; } catch (e) {}
                });
            };
            u(); new Watcher(parentVm, expr, u);
        });
        dirs.class.forEach(expr => {
            const staticCls = el.getAttribute('class') || '';
            const u = () => {
                const v = evalExpr(expr, parentVm);
                let dyn = '';
                if (typeof v === 'string') dyn = v;
                else if (v === true) dyn = 'active';
                else if (v && typeof v === 'object' && !Array.isArray(v)) dyn = Object.keys(v).filter(k => v[k]).join(' ');
                else if (Array.isArray(v)) dyn = v.filter(Boolean).join(' ');
                el.className = (staticCls + ' ' + dyn).trim();
            };
            u(); new Watcher(parentVm, expr, u);
        });
    }

    


    mountChildComponent(node, def) {
        const parentVm = this.vm;

        const staticProps = {};
        const dynamicProps = [];
        const listeners = {};
        const scopedSlotsDefs = {};
        const plainSlotNodes = [];
        
        
        const shellDirectives = { show: [], style: [], class: [] };
        
        const shellStatic = { class: [], style: [], attrs: {} };

        toArray(node.childNodes).forEach(child => {
            if (child.nodeType === 1 && child.tagName && child.tagName.toLowerCase() === 'template') {
                let slotName = null;
                toArray(child.attributes).forEach(attr => {
                    const an = attr.name;
                    if (an === 'slot-scope') slotName = 'default';
                    else if (an.startsWith('#') && an.length > 1) slotName = an.slice(1);
                    else if (an.startsWith('v-slot')) {
                        const m = an.match(/^v-slot(?::(\w+))?$/);
                        slotName = (m && m[1]) || 'default';
                    }
                });
                if (slotName) { scopedSlotsDefs[slotName] = child; return; }
                contentChildren(child).forEach(c => plainSlotNodes.push(c));
            } else if (child.nodeType === 1) {
                plainSlotNodes.push(child);
            } else if (child.nodeType === 3 && child.textContent.trim()) {
                plainSlotNodes.push(child);
            }
        });

        toArray(node.attributes).forEach(attr => {
            const n = attr.name;
            const v = attr.value;

            if (n === 'v-model' || n.startsWith('v-model:')) {
                const modelKey = n === 'v-model' ? 'modelValue' : n.slice(8);
                dynamicProps.push({ key: modelKey, expr: v });
                const evt = 'update:' + modelKey;
                (listeners[evt] = listeners[evt] || []).push({ type: 'model', expr: v });
            } else if (n.startsWith('@') || n.startsWith('v-on:')) {
                const evt = n.startsWith('@') ? n.slice(1) : n.slice(5);
                (listeners[evt] = listeners[evt] || []).push({ type: 'method', expr: v });
            } else if (n === 'v-show') {
                shellDirectives.show.push(v);
            } else if (n === 'class') {
                shellStatic.class.push(v);
            } else if (n === 'style') {
                shellStatic.style.push(v);
            } else if (n === 'id' || n.startsWith('data-') || n.startsWith('aria-')) {
                shellStatic.attrs[n] = v;
            } else if (n.startsWith(':') || n.startsWith('v-bind:')) {
                const key = n.startsWith(':') ? n.slice(1) : n.slice(7);
                if (key === 'style') shellDirectives.style.push(v);
                else if (key === 'class') shellDirectives.class.push(v);
                else dynamicProps.push({ key, expr: v });
            } else if (!n.startsWith('v-') && !n.startsWith('data-') && !n.startsWith('aria-')
                && n !== 'key' && n !== 'slot' && n !== 'ref') {
                let val = v;
                if (v === '') val = true;
                else if (v === 'true') val = true;
                else if (v === 'false') val = false;
                staticProps[n] = val;
            }
        });

        const buildSlotRenders = () => {
            const renders = {};

            if (plainSlotNodes.length > 0) {
                renders.default = () => {
                    const frag = document.createDocumentFragment();
                    
                    
                    
                    
                    
                    const wrap = document.createElement('div');
                    plainSlotNodes.forEach(n => wrap.appendChild(n.cloneNode(true)));
                    this.compile(wrap);
                    while (wrap.firstChild) frag.appendChild(wrap.firstChild);
                    return frag;
                };
            }

            Object.keys(scopedSlotsDefs).forEach(name => {
                const tmpl = scopedSlotsDefs[name];
                renders[name] = (slotProps) => {
                    const scopedVm = Object.create(parentVm);
                    const scopeData = Object.assign({}, slotProps || {});
                    scopedVm.$data = scopeData;
                    scopedVm.$slotProps = slotProps || {};
                    Object.keys(scopeData).forEach(k => {
                        Object.defineProperty(scopedVm, k, {
                            get() { return scopedVm.$data[k]; },
                            set(v) { scopedVm.$data[k] = v; },
                            enumerable: true, configurable: true
                        });
                    });
                    const frag = document.createDocumentFragment();
                    contentChildren(tmpl).forEach(c => {
                        const cloned = c.cloneNode(true);
                        this._compileDetachedAll(cloned, scopedVm).forEach(x => frag.appendChild(x));
                    });
                    return frag;
                };
            });
            return renders;
        };

        let Ctor = def;
        if (typeof Ctor !== 'function') {
            const ComponentCtor = (parentVm && parentVm.constructor) || null;
            const obj = Ctor;
            Ctor = ComponentCtor
                ? function () { return new ComponentCtor(obj); }
                : function () { return obj; };
        }

        let instance;
        try {
            instance = new Ctor();
        } catch (e) {
            console.error('[Compiler] 子组件实例化失败:', e);
            return;
        }

        if (instance && typeof instance.$template === 'undefined') {
            const ComponentCtor = (parentVm && parentVm.constructor) || null;
            if (ComponentCtor && (instance.template || instance.data)) {
                try { instance = new ComponentCtor(instance); }
                catch (e) { return; }
            }
        }
        if (!instance || typeof instance.$template === 'undefined') return;

        instance.$parent = parentVm;
        instance.$slots = instance.$slots || {};
        instance.$scopedSlots = instance.$scopedSlots || {};

        const setProp = (inst, key, val) => {
            if (!(key in inst)) {
                Object.defineProperty(inst, key, {
                    get() { return this.$data[key]; },
                    set(v) { this.$data[key] = v; },
                    enumerable: true, configurable: true
                });
            }
            if (inst.$data && inst.$data.hasOwnProperty(key)) {
                inst[key] = val;
            } else {
                if (inst.$set) inst.$set(inst.$data, key, val);
                else inst.$data[key] = val;
            }
        };

        Object.keys(staticProps).forEach(k => setProp(instance, k, staticProps[k]));

        dynamicProps.forEach(({ key, expr }) => {
            const initVal = evalExpr(expr, parentVm);
            setProp(instance, key, initVal);
            new Watcher(parentVm, expr, (nv) => {
                setProp(instance, key, nv);
            });
        });

        Object.keys(listeners).forEach(evt => {
            listeners[evt].forEach(spec => {
                const handler = (...args) => {
                    if (spec.type === 'model') {
                        this.setModel(spec.expr, args[0]);
                    } else {
                        const parsed = parseMethodCall(spec.expr);
                        if (!parsed) return;
                        const { name: fnName, argList } = parsed;
                        const fn = parentVm[fnName] || (parentVm.$methods && parentVm.$methods[fnName]);
                        if (typeof fn !== 'function') return;
                        if (!argList) {
                            fn.apply(parentVm, args);
                        } else {
                            const argVals = resolveArgValues(argList, parentVm, args[0]);
                            fn.apply(parentVm, argVals);
                        }
                    }
                };
                if (typeof instance.$on === 'function') instance.$on(evt, handler);
            });
        });

        const renders = buildSlotRenders();
        Object.keys(renders).forEach(name => {
            instance.$scopedSlots[name] = renders[name];
            instance.$slots[name] = () => renders[name]({});
        });

        if (node.hasAttribute('ref')) {
            const refName = node.getAttribute('ref');
            if (refName) {
                if (!parentVm.$refs) parentVm.$refs = {};
                parentVm.$refs[refName] = instance;
            }
        }

        let el = createRootElement(instance.$template, instance.$id);
        if (!el) return;
        instance.$el = el;

        if (instance.$options.beforeMount) instance.$options.beforeMount.call(instance);
        new Compiler(instance, el);
        
        if (el.__vif_root_parent) {
            el = el.__vif_root_parent;
            instance.$el = el;
        }
        
        shellStatic.class.forEach(c => { if (c) el.className = (el.className + ' ' + c).trim(); });
        shellStatic.style.forEach(s => { if (s) el.style.cssText += ';' + s; });
        Object.keys(shellStatic.attrs).forEach(k => el.setAttribute(k, shellStatic.attrs[k]));
        this.applyShellDirectives(el, shellDirectives, parentVm);
        if (instance.$options.mounted) instance.$options.mounted.call(instance);

        if (node.parentNode) {
            node.parentNode.replaceChild(el, node);
        } else {
            
            
            node.__compiledEl = el;
        }
    }
}
__e.Compiler = Compiler;
return __e;
})());

__registry.set("face/core/StyleManager.js", (() => {
'use strict';
const __e = {};
class StyleManager {
    static map = new Map();
    static inject(id, css) {
        if (!css || this.map.has(id)) return;
        
        
        
        const el = document.createElement('style');
        el.setAttribute('data-v', id);
        el.textContent = css;
        document.head.appendChild(el);
        this.map.set(id, el);
    }
}
__e.StyleManager = StyleManager;
return __e;
})());

__registry.set("face/core/Component.js", (() => {
'use strict';
const __e = {};
const { observe, defineReactive, set, del } = __mod("face/core/Observer.js");
const { Compiler } = __mod("face/core/Compiler.js");
const { StyleManager } = __mod("face/core/StyleManager.js");
const { Dep } = __mod("face/core/Dep.js");
const { Watcher } = __mod("face/core/Watcher.js");
const { nextTick } = __mod("face/core/Scheduler.js");
const { nextUid, isFunction, isObject, noop, createRootElement } = __mod("face/core/utils.js");

class Component {
    constructor(options) {
        this.$options = options || {};
        this.$methods = this.$options.methods || {};
        this.$template = this.$options.template || '<div></div>';
        this.$style = this.$options.style;
        this.$id = nextUid();
        this.$props = this.$options.props || {};
        this.$emit = this.$emit.bind(this);
        this.$nextTick = nextTick.bind(this);
        this.$set = set;
        this.$delete = del;
        this.$refs = {};
        this.$slots = {};             
        this.$scopedSlots = {};       
        this.$slotProps = {};         
        this._events = {};
        this._watchers = [];
        this._computedWatchers = {};
        this._isDestroyed = false;

        
        this._localComponents = {};
        const localComps = this.$options.components || {};
        Object.keys(localComps).forEach(k => {
            const def = localComps[k];
            this._localComponents[k.toLowerCase()] = def;
            const kebab = k.replace(/([A-Z])/g, (c, _p1, offset) => (offset ? '-' : '') + c.toLowerCase()).toLowerCase();
            this._localComponents[kebab] = def;
        });

        
        this._resolveComponent = (tag) => {
            const name = String(tag || '').toLowerCase();
            const def = this._localComponents[name] || Component.globalComponents[name];
            if (!def) return null;
            if (typeof def !== 'function') {
                return function () { return new Component(def); };
            }
            return def;
        };

        const rawData = this.$options.data ? this.$options.data.call(this) : {};
        
        observe(rawData);
        this.$data = rawData;

        this._initProps();
        this._proxyData();
        this._bindMethods();
        this._initComputed();
        this._initWatch();
        if (this.$style) StyleManager.inject(this.$id, this.$style);
        if (this.$options.created) this.$options.created.call(this);
    }

    




    _initProps() {
        const props = this.$options.props;
        if (!props || Array.isArray(props)) return;
        Object.keys(props).forEach(key => {
            if (key in this.$data) return;
            const spec = props[key];
            let val;
            if (spec && typeof spec === 'object' && 'default' in spec) {
                val = typeof spec.default === 'function' ? spec.default.call(this) : spec.default;
            } else if (spec === Boolean) {
                val = false;
            } else {
                val = undefined;
            }
            set(this.$data, key, val);
        });
    }

    _proxyData() {
        Object.keys(this.$data).forEach(key => {
            if (!(key in this)) {
                Object.defineProperty(this, key, {
                    enumerable: true, configurable: true,
                    get: () => this.$data[key],
                    set: v => { this.$data[key] = v; }
                });
            }
        });
    }

    _bindMethods() {
        Object.keys(this.$methods).forEach(k => { this[k] = this.$methods[k].bind(this); });
    }

    _initComputed() {
        const computed = this.$options.computed;
        if (!computed) return;
        Object.keys(computed).forEach(key => {
            const ud = computed[key];
            const getter = isFunction(ud) ? ud : ud.get;
            const setter = isFunction(ud) ? noop : ud.set;
            this._computedWatchers[key] = new Watcher(this, getter || noop, noop, { lazy: true });
            Object.defineProperty(this, key, {
                enumerable: true, configurable: true,
                get: () => {
                    const w = this._computedWatchers[key];
                    if (w.dirty) w.evaluate();
                    
                    
                    
                    if (Dep.target) w.depend();
                    return w.value;
                },
                set: setter ? v => setter.call(this, v) : noop
            });
        });
    }

    _initWatch() {
        const watch = this.$options.watch;
        if (!watch) return;
        Object.keys(watch).forEach(exp => {
            let h = watch[exp]; let opts = {};
            if (typeof h === 'string') h = this[h];
            else if (isObject(h)) { opts = h; h = h.handler; if (typeof h === 'string') h = this[h]; }
            if (typeof h !== 'function') return;
            const cb = h.bind(this);
            if (opts.immediate) cb(this[exp]);
            new Watcher(this, exp, cb, { deep: !!opts.deep, user: true });
        });
    }

    mount(selector) {
        const container = typeof selector === 'string' ? document.querySelector(selector) : selector;
        if (!container) throw new Error('Mount container not found: ' + selector);
        this.$el = this.render();
        if (this.$options.beforeMount) this.$options.beforeMount.call(this);
        new Compiler(this, this.$el);
        
        if (this.$el.__vif_root_parent) this.$el = this.$el.__vif_root_parent;
        
        if (container.removeAttribute) container.removeAttribute('v-cloak');
        container.appendChild(this.$el);
        if (this.$options.mounted) this.$options.mounted.call(this);
        return this;
    }

    render() {
        return createRootElement(this.$template, this.$id);
    }

    $emit(event, ...args) {
        const handlers = this._events[event];
        if (handlers) handlers.forEach(h => {
            try { h.apply(this, args); } catch (e) { console.error(e); }
        });
        const parent = this.$parent;
        if (parent && parent.$emit) {
            const onName = 'on' + event.charAt(0).toUpperCase() + event.slice(1);
            const fn = parent[onName] || (parent.$methods && parent.$methods[onName]);
            if (typeof fn === 'function') fn.apply(parent, args);
            parent.$emit(event, ...args);
        }
    }

    $on(e, h) { (this._events[e] = this._events[e] || []).push(h); }

    $off(e, h) {
        if (!h) delete this._events[e];
        else {
            const i = (this._events[e] || []).indexOf(h);
            if (i >= 0) this._events[e].splice(i, 1);
        }
    }

    $forceUpdate() { (this._watchers || []).forEach(w => w.update()); }

    $destroy() {
        if (this._isDestroyed) return;
        if (this.$options.beforeDestroy) this.$options.beforeDestroy.call(this);
        (this._watchers || []).forEach(w => w.teardown());
        Object.keys(this._computedWatchers || {}).forEach(k => this._computedWatchers[k].teardown());
        if (this.$el && this.$el.parentNode) this.$el.parentNode.removeChild(this.$el);
        this._isDestroyed = true;
        if (this.$options.destroyed) this.$options.destroyed.call(this);
    }
}

Component.globalComponents = {};






Component.register = function (name, def) {
    const factory = (typeof def === 'function')
        ? def
        : function () { return new Component(def); };
    Component.globalComponents[String(name).toLowerCase()] = factory;
    return factory;
};
__e.Component = Component;
return __e;
})());

__registry.set("face/core/Router.js", (() => {
'use strict';
const __e = {};
class Router {
    constructor(opts = {}) {
        this.mode = opts.mode || 'hash';
        this.routes = opts.routes || [];
        this.beforeEach = opts.beforeEach || null;
        this.current = { path: '/', query: {}, route: null };
        this._handlers = [];
        this._started = false;
        this._onPopState = () => this._resolve();
        this._onHashChange = () => this._resolve();
    }

    addRoutes(routes) {
        this.routes.push(...routes);
        return this;
    }

    onChange(handler) {
        this._handlers.push(handler);
        return () => {
            const i = this._handlers.indexOf(handler);
            if (i >= 0) this._handlers.splice(i, 1);
        };
    }

    push(path) {
        if (this.mode === 'hash') {
            window.location.hash = '#' + path;
        } else {
            try { history.pushState(null, '', path); } catch (e) { window.location.hash = '#' + path; }
            this._resolve();
        }
    }

    replace(path) {
        if (this.mode === 'hash') {
            const url = window.location.href.split('#')[0] + '#' + path;
            window.location.replace(url);
        } else {
            try { history.replaceState(null, '', path); } catch (e) {}
            this._resolve();
        }
    }

    back() { window.history.back(); }

    start() {
        if (this._started) return;
        this._started = true;
        if (this.mode === 'hash') {
            window.addEventListener('hashchange', this._onHashChange);
        } else {
            window.addEventListener('popstate', this._onPopState);
        }
        this._resolve();
    }

    stop() {
        window.removeEventListener('hashchange', this._onHashChange);
        window.removeEventListener('popstate', this._onPopState);
        this._started = false;
    }

    _parseUrl() {
        let full;
        if (this.mode === 'hash') {
            full = window.location.hash.slice(1) || '/';
        } else {
            full = window.location.pathname + window.location.search;
        }
        const [path, qs] = full.split('?');
        const query = {};
        if (qs) {
            qs.split('&').forEach(p => {
                if (!p) return;
                const [k, v] = p.split('=');
                query[decodeURIComponent(k)] = decodeURIComponent(v || '');
            });
        }
        return { path: path || '/', query };
    }

    _match(path) {
        return this.routes.find(r => r.path === path)
            || this.routes.find(r => r.path === '*')
            || null;
    }

    _resolve() {
        const { path, query } = this._parseUrl();
        const route = this._match(path);
        const to = { path, query, route, params: {} };
        const proceed = () => {
            this.current = to;
            this._handlers.forEach(h => { try { h(to); } catch (e) { console.error(e); } });
        };
        if (this.beforeEach) {
            try {
                const r = this.beforeEach(to, this.current, proceed);
                
                if (r && typeof r.then === 'function') r.then(() => {}).catch(() => {});
            } catch (e) {
                console.error('[Router] beforeEach 异常', e);
                proceed();
            }
        } else {
            proceed();
        }
    }
}

function createRouter(opts) { return new Router(opts); }
__e.Router = Router;
__e.createRouter = createRouter;
return __e;
})());

__registry.set("face/core/VNode.js", (() => {
'use strict';
const __e = {};
class VNode {
    constructor(tag, data, children, text) {
        this.tag = tag; this.data = data; this.children = children; this.text = text;
        this.elm = null; this.context = undefined; this.key = data ? data.key : undefined;
    }
}
const createVNode = (tag, data, children, text) => new VNode(tag, data, children, text);
const createTextVNode = text => new VNode(undefined, undefined, undefined, text);
const createEmptyVNode = () => new VNode(undefined, undefined, undefined, '');
__e.VNode = VNode;
__e.createVNode = createVNode;
__e.createTextVNode = createTextVNode;
__e.createEmptyVNode = createEmptyVNode;
return __e;
})());

__registry.set("face/core/Patch.js", (() => {
'use strict';
const __e = {};
const { isElement } = __mod("face/core/utils.js");
const BOOL_ATTRS = new Set(['checked', 'selected', 'disabled', 'readonly', 'multiple', 'hidden', 'autofocus', 'required']);
const PROP_ATTRS = new Set(['value', 'innerHTML', 'textContent']);

function createElm(vnode, parentElm) {
    if (vnode.tag === undefined) {
        vnode.elm = document.createTextNode(vnode.text == null ? '' : vnode.text);
        if (parentElm) parentElm.appendChild(vnode.elm);
        return vnode.elm;
    }
    const elm = vnode.tag === 'svg' ? document.createElementNS('http://www.w3.org/2000/svg', 'svg') : document.createElement(vnode.tag);
    vnode.elm = elm;
    if (vnode.data) updateDomProps(elm, {}, vnode.data);
    if (Array.isArray(vnode.children)) vnode.children.forEach(c => createElm(c, elm));
    else if (vnode.text != null) elm.textContent = vnode.text;
    if (parentElm) parentElm.appendChild(elm);
    return elm;
}

function patchVnode(oldV, v) {
    if (oldV === v) return;
    const elm = v.elm = oldV.elm;
    if (!elm) return createElm(v);
    if (v.tag === undefined) {
        if (oldV.text !== v.text) elm.nodeValue = v.text == null ? '' : v.text;
        return elm;
    }
    updateDomProps(elm, oldV.data || {}, v.data || {});
    const oldCh = oldV.children, ch = v.children;
    if (Array.isArray(ch) && Array.isArray(oldCh)) updateChildren(elm, oldCh, ch);
    else if (Array.isArray(ch)) { elm.textContent = ''; ch.forEach(c => createElm(c, elm)); }
    else if (v.text != null && oldV.text !== v.text) elm.textContent = v.text;
    return elm;
}

function patch(oldV, v) {
    if (!v) return;
    if (!oldV || !oldV.elm) return createElm(v);
    if (oldV.tag !== v.tag) {
        const newElm = createElm(v);
        if (oldV.elm.parentNode) oldV.elm.parentNode.replaceChild(newElm, oldV.elm);
        return newElm;
    }
    return patchVnode(oldV, v);
}

function updateDomProps(elm, oldD, newD) {
    const keys = new Set([...Object.keys(oldD), ...Object.keys(newD)]);
    keys.forEach(k => {
        if (k === 'key' || k === '_listeners' || k.startsWith('on') || k.startsWith('_')) return;
        const ov = oldD[k], nv = newD[k];
        if (ov === nv) return;
        if (k === 'class' || k === 'className') elm.className = nv == null ? '' : String(nv);
        else if (k === 'style') applyStyle(elm, ov, nv);
        else if (BOOL_ATTRS.has(k)) { if (nv) elm.setAttribute(k, k); else elm.removeAttribute(k); }
        else if (PROP_ATTRS.has(k)) { try { elm[k] = nv == null ? '' : nv; } catch (e) {} }
        else if (nv === false || nv == null) elm.removeAttribute(k);
        else elm.setAttribute(k, nv === true ? '' : String(nv));
    });
}

function applyStyle(elm, os, ns) {
    const o = normalizeStyle(os), n = normalizeStyle(ns);
    const keys = new Set([...Object.keys(o || {}), ...Object.keys(n || {})]);
    keys.forEach(k => {
        if (o && o[k] === n?.[k]) return;
        if (!n || n[k] == null) elm.style[k] = '';
        else elm.style[k] = n[k];
    });
}

function normalizeStyle(s) {
    if (!s) return {};
    if (typeof s === 'string') {
        const o = {};
        s.split(';').forEach(p => {
            const [k, ...v] = p.split(':');
            if (k && v.length) {
                const key = k.trim().replace(/-([a-z])/g, (_, c) => c.toUpperCase());
                o[key] = v.join(':').trim();
            }
        });
        return o;
    }
    return s;
}

function updateChildren(parentElm, oldCh, newCh) {
    const oldMap = new Map();
    oldCh.forEach(v => { if (v.key != null) oldMap.set(v.key, v); });
    const newKeys = new Set(newCh.map(v => v.key).filter(k => k != null));
    oldCh.forEach(v => { if (v.key != null && !newKeys.has(v.key) && v.elm && v.elm.parentNode) v.elm.parentNode.removeChild(v.elm); });
    let refElm = null;
    for (let i = newCh.length - 1; i >= 0; i--) {
        const v = newCh[i];
        let elm;
        if (v.key != null && oldMap.has(v.key)) {
            const ov = oldMap.get(v.key);
            patchVnode(ov, v);
            elm = v.elm;
            if (elm.nextSibling !== refElm) parentElm.insertBefore(elm, refElm);
        } else {
            elm = createElm(v);
            parentElm.insertBefore(elm, refElm);
        }
        refElm = elm;
    }
}
__e.createElm = createElm;
__e.patchVnode = patchVnode;
__e.patch = patch;
return __e;
})());

__registry.set("face/core/icons.js", (() => {
'use strict';
const __e = {};
const registry = Object.create(null);
const tones = Object.create(null);
const emojiMap = Object.create(null);
const aliases = Object.create(null);

const SVG_OPEN = '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">';

function registerIcons(map) {
    if (!map || typeof map !== 'object') return;
    Object.keys(map).forEach(k => { registry[k] = map[k]; });
}

function registerIconTones(map) {
    if (!map || typeof map !== 'object') return;
    Object.keys(map).forEach(k => { tones[k] = map[k]; });
}

function registerEmojiMap(map) {
    if (!map || typeof map !== 'object') return;
    Object.keys(map).forEach(k => { emojiMap[k] = map[k]; });
}

function registerIconAliases(map) {
    if (!map || typeof map !== 'object') return;
    Object.keys(map).forEach(k => { aliases[k] = map[k]; });
}

function registerIconCatalog(catalog = {}) {
    registerIconTones(catalog.tones);
    registerIcons(catalog.icons);
    registerEmojiMap(catalog.emojiMap);
    registerIconAliases(catalog.aliases);
}

function hasIcon(name) {
    const key = String(name == null ? '' : name).trim();
    return !!registry[aliases[key] || key];
}

function iconNames() {
    return Object.keys(registry).sort();
}

function iconTones() {
    return Object.assign({}, tones);
}

function getIconBody(name) {
    const key = String(name == null ? '' : name).trim();
    const mapped = aliases[key] || key;
    return registry[mapped] || registry[emojiMap[key] && emojiMap[key][0]] || '';
}







function resolveIcon(name, tone) {
    let key = String(name == null ? '' : name).trim();
    let resolvedTone = tone && tone !== 'inherit' ? String(tone).trim() : '';
    const emoji = emojiMap[key];
    if (emoji) {
        key = emoji[0];
        if (!resolvedTone) resolvedTone = emoji[1] || '';
    }
    key = aliases[key] || key;
    const body = registry[key];
    if (!body) return '';
    const color = tones[resolvedTone] || (/^#[0-9a-fA-F]{3,8}$/.test(resolvedTone) ? resolvedTone : '');
    const stroke = color || 'currentColor';
    return SVG_OPEN.replace('stroke="currentColor"', 'stroke="' + stroke + '"') + body + '</svg>';
}
__e.registerIcons = registerIcons;
__e.registerIconTones = registerIconTones;
__e.registerEmojiMap = registerEmojiMap;
__e.registerIconAliases = registerIconAliases;
__e.registerIconCatalog = registerIconCatalog;
__e.hasIcon = hasIcon;
__e.iconNames = iconNames;
__e.iconTones = iconTones;
__e.getIconBody = getIconBody;
__e.resolveIcon = resolveIcon;
return __e;
})());

__registry.set("lib/icons.js", (() => {
'use strict';
const __e = {};
const TONES = {"ink":"#1A1A1A","brand":"#87AAEB","success":"#17815F","warn":"#B06A0A","danger":"#C63F3F","muted":"#666666","white":"#FFFFFF"};
const ALIASES = {"qr-code":"q-r-code","plus-circle":"plus","close":"close","info":"alert","check":"check","error":"x-circle","warning":"alert","sun":"bulb","moon":"circle","home":"brand-logo","copy":"clipboard","code":"code-block","drag":"pointer","caret-down":"arrow-down","chevron-down":"arrow-down","chevron-left":"arrow-left","chevron-right":"arrow-right","chevron-up":"arrow-up","menu":"layers","logout":"plug"};
const EMOJI_MAP = {"❌":["x","danger"],"→":["arrow","muted"],"✅":["check","success"],"★":["star","warn"],"📄":["file","ink"],"📋":["clipboard","ink"],"🚀":["rocket","brand"],"🔄":["refresh","ink"],"⚙":["settings","ink"],"⚠":["alert","warn"],"🗑":["trash","ink"],"📁":["folder","ink"],"📦":["package","ink"],"🔌":["plug","ink"],"🔍":["search","ink"],"📥":["download","ink"],"✖":["close","danger"],"✓":["check","success"],"⬇":["arrow","ink"],"📊":["chart","ink"],"📌":["pin","ink"],"💾":["save","ink"],"⚡":["zap","brand"],"🧠":["brain","ink"],"📤":["upload","ink"],"📂":["folder","ink"],"🔗":["link","ink"],"✕":["close","danger"],"📚":["book","ink"],"📝":["edit","ink"],"✗":["close","danger"],"✎":["edit","ink"],"↻":["refresh","ink"],"🖥":["monitor","ink"],"🎨":["palette","ink"],"✏":["edit","ink"],"🌐":["globe","ink"],"📖":["book","ink"],"💻":["laptop","ink"],"💡":["bulb","warn"],"✦":["star","brand"],"🖱":["mouse","ink"],"🟢":["check","success"],"➕":["plus","ink"],"🧱":["layers","ink"],"↑":["arrow","ink"],"⬆":["arrow","ink"],"📡":["wifi","ink"],"🎬":["play","ink"],"🖼":["image","ink"],"📭":["mail","ink"],"⚪":["circle","ink"],"🕸":["web","ink"],"🔐":["lock","brand"],"💬":["chat","ink"],"📎":["clipboard","ink"],"🤖":["robot","brand"],"↗":["arrow","ink"],"⬡":["hexagon","ink"],"🧵":["thread","ink"],"🗄":["archive","ink"],"💽":["disk","ink"],"👁":["monitor","brand"],"🧰":["toolbox","ink"],"🔧":["wrench","ink"],"🕷":["spider","ink"],"🛡":["shield","ink"],"🗜":["toolbox","ink"],"🔑":["key","ink"],"⇄":["sync","ink"],"↶":["undo","ink"],"↷":["redo","ink"],"🧹":["brush","ink"],"🎯":["target","ink"],"📷":["camera","ink"],"↩":["undo","ink"],"🗂":["folder","ink"],"⬛":["square","ink"],"📘":["book","brand"],"🧑‍🚀":["rocket","brand"],"👉":["pointer","ink"],"🗃":["archive","ink"],"★★★":["star","warn"],"🏛":["building","ink"],"🧩":["puzzle","ink"],"👈":["pointer","ink"],"🔷":["brand","brand"],"📈":["chart","brand"],"🏗":["building","ink"],"🧮":["calculator","ink"],"🍎":["apple","ink"],"🐧":["linux","ink"],"🔒":["lock","ink"],"✨":["sparkle","brand"],"📐":["ruler","ink"],"↖":["arrow","ink"],"⛶":["maximize","ink"],"♲":["recycle","ink"],"📑":["file","ink"],"🔎":["search","ink"],"🛰":["satellite","ink"],"➤":["arrow","brand"],"🧪":["beaker","brand"],"🌀":["spinner","ink"],"🎛":["sliders","ink"],"🔵":["circle","brand"],"🥫":["archive","ink"],"🔺":["triangle","warn"],"⭕":["circle","ink"],"🪟":["windows","ink"],"☕":["coffee","ink"],"💿":["cd","ink"],"🔥":["fire","danger"],"🎮":["gamepad","ink"],"🔊":["volume","ink"],"🧑":["user","ink"],"🐬":["database","brand"],"🔴":["circle","danger"],"🟦":["square","brand"],"🐘":["database","brand"],"😞":["alert","warn"],"⭐":["star","warn"],"👀":["monitor","brand"],"✍":["edit","ink"],"👥":["users","ink"],"👍":["thumb","success"],"🏆":["trophy","warn"],"⛔":["ban","danger"],"↳":["arrow","muted"],"❓":["help","ink"],"📀":["disk","ink"],"🟡":["circle","warn"],"🖧":["network","ink"],"♻":["recycle","success"],"🔁":["repeat","ink"],"🔢":["hash","ink"],"💰":["wallet","ink"],"📅":["calendar","ink"],"🏷":["tag","ink"],"🧭":["compass","ink"],"🔘":["toggle","ink"],"🅷":["hash","brand"]};
const ICONS = Object.freeze({"alert":"<path d=\"M12 3 2 20h20z\"/><path d=\"M12 9v5m0 3h.01\"/>","apple":"<path d=\"M15 3c1 0 2 .5 2.5 1.5A4 4 0 0 1 15 8c-1 0-2-.5-2.5-1.5A4 4 0 0 1 15 3zM19 14c0 3-2 6-4 6-1 0-1.5-.7-2.5-.7S11 20 10 20c-2 0-4-3-4-6 0-2.5 1.5-4 3.5-4 1 0 1.5.6 2.5.6s1.5-.6 2.5-.6C17 10 19 11.5 19 14z\"/>","archive":"<rect x=\"3\" y=\"4\" width=\"18\" height=\"4\" rx=\"1\"/><path d=\"M5 8v11a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8M10 12h4\"/>","arrow-down":"<path d=\"M12 4v16m-6-6 6 6 6-6\"/>","arrow-left":"<path d=\"M20 12H4m6-6-6 6 6 6\"/>","arrow-right":"<path d=\"M4 12h16m-6-6 6 6-6 6\"/>","arrow-up":"<path d=\"M12 20V4m-6 6 6-6 6 6\"/>","ban":"<circle cx=\"12\" cy=\"12\" r=\"9\"/><path d=\"m6 6 12 12\"/>","beaker":"<path d=\"M9 3h6m-5 0v7L5 20a1 1 0 0 0 1 1h12a1 1 0 0 0 1-1l-5-10V3M7 15h10\"/>","book":"<path d=\"M4 4a2 2 0 0 1 2-2h13v18H6a2 2 0 0 0-2 2z\"/><path d=\"M4 18a2 2 0 0 1 2-2h13\"/>","brain":"<path d=\"M9 4a3 3 0 0 0-3 3 3 3 0 0 0-2 5 3 3 0 0 0 2 5 3 3 0 0 0 3 3V4zm6 0a3 3 0 0 1 3 3 3 3 0 0 1 2 5 3 3 0 0 1-2 5 3 3 0 0 1-3 3V4zM9 10h6\"/>","brand-logo":"<path d=\"m12 2 9 5v10l-9 5-9-5V7z\"/><path d=\"M12 6v12M7.5 9l4.5 3 4.5-3\"/>","brush":"<path d=\"m14 4 6 6-8 8H6v-6z\"/><path d=\"M6 18c-2 1-3 2-3 3 2 0 4-1 5-3\"/>","building":"<rect x=\"4\" y=\"3\" width=\"16\" height=\"18\" rx=\"2\"/><path d=\"M9 7h.01M15 7h.01M9 11h.01M15 11h.01M9 15h.01M15 15h.01M10 21v-3h4v3\"/>","bulb":"<path d=\"M9 18h6m-5 3h4M8 15a6 6 0 1 1 8 0c-1 1-1 2-1 3H9c0-1 0-2-1-3z\"/>","calculator":"<rect x=\"4\" y=\"3\" width=\"16\" height=\"18\" rx=\"2\"/><path d=\"M8 7h8M8 12h.01M12 12h.01M16 12h.01M8 16h.01M12 16h.01M16 16h.01\"/>","calendar":"<rect x=\"3\" y=\"5\" width=\"18\" height=\"16\" rx=\"2\"/><path d=\"M7 3v4m10-4v4M3 10h18\"/>","camera":"<rect x=\"3\" y=\"7\" width=\"18\" height=\"14\" rx=\"2\"/><circle cx=\"12\" cy=\"14\" r=\"3.5\"/><path d=\"M8 7 9.5 4h5L16 7\"/>","cd":"<circle cx=\"12\" cy=\"12\" r=\"9\"/><circle cx=\"12\" cy=\"12\" r=\"2.5\"/><path d=\"M12 3a9 9 0 0 1 9 9\"/>","chart":"<path d=\"M4 20V10m6 10V4m6 16v-7m6 7H2\"/>","chat":"<path d=\"M21 12a8 8 0 0 1-8 8H7l-4 2 1-5a8 8 0 1 1 17-5z\"/><path d=\"M8 12h.01M12 12h.01M16 12h.01\"/>","check":"<path d=\"m5 13 4 4L19 7\"/>","check-circle":"<circle cx=\"12\" cy=\"12\" r=\"9\"/><path d=\"m8 12 3 3 5-6\"/>","circle":"<circle cx=\"12\" cy=\"12\" r=\"8\"/>","clipboard":"<rect x=\"6\" y=\"5\" width=\"12\" height=\"16\" rx=\"2\"/><path d=\"M9 5V3h6v2M9 11h6M9 15h6\"/>","close":"<path d=\"m6 6 12 12M18 6 6 18\"/>","coffee":"<path d=\"M4 8h13v7a5 5 0 0 1-5 5H9a5 5 0 0 1-5-5zM17 9h2a2 2 0 0 1 0 4h-2M7 3v2m4-2v2\"/>","compass":"<circle cx=\"12\" cy=\"12\" r=\"9\"/><path d=\"m15 9-2 4-4 2 2-4z\"/>","database":"<ellipse cx=\"12\" cy=\"5\" rx=\"8\" ry=\"3\"/><path d=\"M4 5v14c0 1.7 3.6 3 8 3s8-1.3 8-3V5\"/><path d=\"M4 12c0 1.7 3.6 3 8 3s8-1.3 8-3\"/>","disk":"<rect x=\"3\" y=\"5\" width=\"18\" height=\"14\" rx=\"2\"/><circle cx=\"12\" cy=\"12\" r=\"3.5\"/><path d=\"M7 9h.01\"/>","download":"<path d=\"M12 3v12m0 0 4-4m-4 4-4-4M4 17v2a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-2\"/>","edit":"<path d=\"m4 20 4-1 11-11-3-3L5 16zM14 6l3 3\"/>","file":"<path d=\"M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8z\"/><path d=\"M14 3v5h5\"/>","file-plus":"<path d=\"M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h4\"/><path d=\"M14 3v5h5\"/><path d=\"M17 14v6M14 17h6\"/>","file-text":"<path d=\"M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8z\"/><path d=\"M14 3v5h5M8 13h8M8 17h6\"/>","fire":"<path d=\"M12 22a7 7 0 0 0 7-7c0-3-2-5-3-7-1 2-2 2-3 2 0-3-1-5-3-7 0 4-5 5-5 12a7 7 0 0 0 7 7z\"/>","folder":"<path d=\"M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z\"/>","folder-open":"<path d=\"M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v2H3z\"/><path d=\"m3 11 2 8a2 2 0 0 0 2 1.5h12a2 2 0 0 0 2-1.5l2-8z\"/>","gamepad":"<path d=\"M7 8h10a5 5 0 0 1 5 5v3a3 3 0 0 1-5 2l-2-2H9l-2 2a3 3 0 0 1-5-2v-3a5 5 0 0 1 5-5zM7 12v4m-2-2h4M16 13h.01M18 15h.01\"/>","globe":"<circle cx=\"12\" cy=\"12\" r=\"9\"/><path d=\"M3 12h18M12 3c2.5 2.5 3.8 5.6 3.8 9S14.5 18.5 12 21c-2.5-2.5-3.8-5.6-3.8-9S9.5 5.5 12 3z\"/>","hash":"<path d=\"M9 3 7 21m10-18-2 18M4 9h16M3 15h16\"/>","help":"<circle cx=\"12\" cy=\"12\" r=\"9\"/><path d=\"M9.5 9a2.5 2.5 0 1 1 4 2c-1 .7-1.5 1.2-1.5 2.5M12 17h.01\"/>","hexagon":"<path d=\"m12 3 8 4.5v9L12 21l-8-4.5v-9z\"/>","image":"<rect x=\"3\" y=\"4\" width=\"18\" height=\"16\" rx=\"2\"/><circle cx=\"8.5\" cy=\"9\" r=\"1.5\"/><path d=\"m3 17 5-5 4 4 3-3 6 6\"/>","key":"<circle cx=\"8\" cy=\"15\" r=\"4\"/><path d=\"m11 12 9-9m-3 3 2 2m-5 1 2 2\"/>","laptop":"<rect x=\"4\" y=\"5\" width=\"16\" height=\"11\" rx=\"2\"/><path d=\"M2 20h20\"/>","layers":"<path d=\"m12 3 9 5-9 5-9-5z\"/><path d=\"m3 12 9 5 9-5M3 16l9 5 9-5\"/>","link":"<path d=\"M10 13a5 5 0 0 0 7.5.5l2-2a5 5 0 0 0-7-7l-1 1\"/><path d=\"M14 11a5 5 0 0 0-7.5-.5l-2 2a5 5 0 0 0 7 7l1-1\"/>","linux":"<path d=\"M12 3a5 5 0 0 0-5 5c0 2-1 3-2 5 0 4 3 7 7 7s7-3 7-7c-1-2-2-3-2-5a5 5 0 0 0-5-5z\"/><path d=\"M9 12h.01M15 12h.01M10 16c1 1 3 1 4 0\"/>","lock":"<rect x=\"5\" y=\"10\" width=\"14\" height=\"11\" rx=\"2\"/><path d=\"M8 10V7a4 4 0 0 1 8 0v3\"/>","mail":"<rect x=\"3\" y=\"5\" width=\"18\" height=\"14\" rx=\"2\"/><path d=\"m3 7 9 6 9-6\"/>","maximize":"<path d=\"M8 3H3v5m13-5h5v5M8 21H3v-5m13 5h5v-5\"/>","minimize":"<path d=\"M8 3v5H3m13-5v5h5M8 21v-5H3m13 5v-5h5\"/>","monitor":"<rect x=\"3\" y=\"4\" width=\"18\" height=\"13\" rx=\"2\"/><path d=\"M8 21h8m-4-4v4\"/>","mouse":"<rect x=\"6\" y=\"2\" width=\"12\" height=\"20\" rx=\"6\"/><path d=\"M12 2v8\"/>","network":"<circle cx=\"12\" cy=\"5\" r=\"2.5\"/><circle cx=\"5\" cy=\"18\" r=\"2.5\"/><circle cx=\"19\" cy=\"18\" r=\"2.5\"/><path d=\"M11 7 6 16m7-9 5 9M7.5 18h9\"/>","package":"<path d=\"m12 3 9 4.5v9L12 21l-9-4.5v-9z\"/><path d=\"m3 7.5 9 4.5 9-4.5M12 12v9M7.5 5.2l9 4.6\"/>","palette":"<path d=\"M12 3a9 9 0 0 0 0 18h1.5a2 2 0 0 0 1.5-3.3 2 2 0 0 1 1.5-3.2H18a3 3 0 0 0 3-3A9 9 0 0 0 12 3z\"/><circle cx=\"7.5\" cy=\"11\" r=\"1\"/><circle cx=\"10\" cy=\"7\" r=\"1\"/><circle cx=\"15\" cy=\"7.5\" r=\"1\"/>","panel-left":"<rect x=\"3\" y=\"4\" width=\"18\" height=\"16\" rx=\"2\"/><path d=\"M9 4v16\"/>","panel-right":"<rect x=\"3\" y=\"4\" width=\"18\" height=\"16\" rx=\"2\"/><path d=\"M15 4v16\"/>","pin":"<path d=\"M12 21v-7m-4-9h8l-1 5 3 3H6l3-3z\"/>","play":"<path d=\"M7 4v16l13-8z\"/>","plug":"<path d=\"M9 3v5m6-5v5M6 8h12v3a6 6 0 0 1-12 0zM12 17v4\"/>","plus":"<path d=\"M12 5v14M5 12h14\"/>","plus-circle":"<circle cx=\"12\" cy=\"12\" r=\"9\"/><path d=\"M12 8v8M8 12h8\"/>","pointer":"<path d=\"m5 3 6 18 2-7 8-2z\"/>","puzzle":"<path d=\"M10 3a2 2 0 1 1 4 0v1h4a2 2 0 0 1 2 2v4h1a2 2 0 1 1 0 4h-1v4a2 2 0 0 1-2 2h-4v-1a2 2 0 1 0-4 0v1H6a2 2 0 0 1-2-2v-4H3a2 2 0 1 1 0-4h1V6a2 2 0 0 1 2-2h4z\"/>","recycle":"<path d=\"m9 5 3-3 3 3M7 7 4 12l3 3m10-8 3 5-3 3M9 20h6l2-4M5 15l-1 3 3 2\"/>","redo":"<path d=\"M20 9H9a5 5 0 0 0 0 10h5M20 9l-4-4m4 4-4 4\"/>","refresh":"<path d=\"M20 11a8 8 0 0 0-14-5L4 8m0-5v5h5M4 13a8 8 0 0 0 14 5l2-2m0 5v-5h-5\"/>","repeat":"<path d=\"M4 8V6a2 2 0 0 1 2-2h12l-3-3m3 3-3 3M20 16v2a2 2 0 0 1-2 2H6l3 3m-3-3 3-3\"/>","robot":"<rect x=\"4\" y=\"8\" width=\"16\" height=\"12\" rx=\"3\"/><path d=\"M12 4v4M8 13h.01M16 13h.01M9 17h6\"/><circle cx=\"12\" cy=\"4\" r=\"1\"/>","rocket":"<path d=\"M12 3c4 2 6 6 6 11l-6 4-6-4c0-5 2-9 6-11z\"/><circle cx=\"12\" cy=\"10\" r=\"2\"/><path d=\"m6 16-2 4 4-2m10-2 2 4-4-2M9 21h6\"/>","ruler":"<path d=\"m4 16 12-12 4 4L8 20zM8 12l2 2m2-6 2 2m2-6 2 2\"/>","satellite":"<circle cx=\"12\" cy=\"12\" r=\"3\"/><path d=\"m14.5 9.5 6-6M5 5l3.5 3.5M9.5 14.5l-6 6M4 9l5-5m6 16 5-5\"/>","save":"<path d=\"M5 3h12l3 3v15H4V3z\"/><path d=\"M8 3v6h8V3M8 21v-7h8v7\"/>","search":"<circle cx=\"11\" cy=\"11\" r=\"7\"/><path d=\"m20 20-4-4\"/>","settings":"<circle cx=\"12\" cy=\"12\" r=\"3\"/><path d=\"M19.4 15a1.6 1.6 0 0 0 .3 1.8l.1.1a2 2 0 1 1-2.8 2.8l-.1-.1a1.6 1.6 0 0 0-1.8-.3 1.6 1.6 0 0 0-1 1.5V21a2 2 0 1 1-4 0v-.1a1.6 1.6 0 0 0-1-1.5 1.6 1.6 0 0 0-1.8.3l-.1.1a2 2 0 1 1-2.8-2.8l.1-.1a1.6 1.6 0 0 0 .3-1.8 1.6 1.6 0 0 0-1.5-1H3a2 2 0 1 1 0-4h.1a1.6 1.6 0 0 0 1.5-1 1.6 1.6 0 0 0-.3-1.8l-.1-.1a2 2 0 1 1 2.8-2.8l.1.1a1.6 1.6 0 0 0 1.8.3H9a1.6 1.6 0 0 0 1-1.5V3a2 2 0 1 1 4 0v.1a1.6 1.6 0 0 0 1 1.5 1.6 1.6 0 0 0 1.8-.3l.1-.1a2 2 0 1 1 2.8 2.8l-.1.1a1.6 1.6 0 0 0-.3 1.8V9a1.6 1.6 0 0 0 1.5 1H21a2 2 0 1 1 0 4h-.1a1.6 1.6 0 0 0-1.5 1z\"/>","shield":"<path d=\"M12 3 4 6v6c0 5 3.4 8.3 8 9 4.6-.7 8-4 8-9V6z\"/><path d=\"m9 12 2 2 4-4\"/>","sliders":"<path d=\"M4 7h10m4 0h2M4 17h4m4 0h8\"/><circle cx=\"16\" cy=\"7\" r=\"2\"/><circle cx=\"10\" cy=\"17\" r=\"2\"/>","sparkle":"<path d=\"m12 3 1.8 5.2L19 10l-5.2 1.8L12 17l-1.8-5.2L5 10l5.2-1.8zM19 16l.8 2.2L22 19l-2.2.8L19 22l-.8-2.2L16 19l2.2-.8z\"/>","spider":"<ellipse cx=\"12\" cy=\"13\" rx=\"3.5\" ry=\"4.5\"/><circle cx=\"12\" cy=\"7\" r=\"2\"/><path d=\"M8 11 3 8m13 3 5-3M8 15l-5 3m13-3 5 3M9 5 6 2m9 3 3-3\"/>","spinner":"<path d=\"M12 3a9 9 0 1 0 9 9\"/><path d=\"M12 3v4\"/>","square":"<rect x=\"4\" y=\"4\" width=\"16\" height=\"16\" rx=\"2\"/>","star":"<path d=\"m12 3 2.7 5.6 6.1.9-4.4 4.3 1 6.1-5.4-2.9-5.4 2.9 1-6.1L3.2 9.5l6.1-.9z\"/>","sync":"<path d=\"M4 8h12l-3-3m3 3-3 3M20 16H8l3 3m-3-3 3-3\"/>","tag":"<path d=\"M3 12V4a1 1 0 0 1 1-1h8l9 9-9 9z\"/><circle cx=\"7.5\" cy=\"7.5\" r=\"1.2\"/>","target":"<circle cx=\"12\" cy=\"12\" r=\"9\"/><circle cx=\"12\" cy=\"12\" r=\"5\"/><circle cx=\"12\" cy=\"12\" r=\"1.5\"/>","thread":"<path d=\"M7 4c-2 2-2 5 0 7s2 5 0 9m10-16c-2 2-2 5 0 7s2 5 0 9M9 8h6m-6 5h6m-6 5h6\"/>","thumb":"<path d=\"M7 10v11H4a1 1 0 0 1-1-1v-9a1 1 0 0 1 1-1zM7 10l4-7a2 2 0 0 1 3 2l-1 5h6a2 2 0 0 1 2 2l-2 7a2 2 0 0 1-2 2H7\"/>","toggle":"<rect x=\"2\" y=\"7\" width=\"20\" height=\"10\" rx=\"5\"/><circle cx=\"16\" cy=\"12\" r=\"3\"/>","toolbox":"<rect x=\"3\" y=\"8\" width=\"18\" height=\"13\" rx=\"2\"/><path d=\"M9 8V6a2 2 0 0 1 2-2h2a2 2 0 0 1 2 2v2M3 13h18m-9 0v3\"/>","trash":"<path d=\"M4 7h16M9 7V4h6v3m3 0-1 14H7L6 7M10 11v6m4-6v6\"/>","triangle":"<path d=\"M12 4 3 20h18z\"/>","trophy":"<path d=\"M8 4h8v6a4 4 0 0 1-8 0zM8 6H5v2a3 3 0 0 0 3 3m8-5h3v2a3 3 0 0 1-3 3m-4 4v4m-3 0h6\"/>","undo":"<path d=\"M4 9h11a5 5 0 0 1 0 10h-5M4 9l4-4M4 9l4 4\"/>","upload":"<path d=\"M12 21V9m0 0 4 4m-4-4-4 4M4 7V5a2 2 0 0 1 2-2h12a2 2 0 0 1 2 2v2\"/>","user":"<circle cx=\"12\" cy=\"8\" r=\"4\"/><path d=\"M4 21a8 8 0 0 1 16 0\"/>","users":"<circle cx=\"9\" cy=\"8\" r=\"3\"/><path d=\"M3 20a6 6 0 0 1 12 0\"/><circle cx=\"17\" cy=\"9\" r=\"2.5\"/><path d=\"M16 15a5 5 0 0 1 5 5\"/>","volume":"<path d=\"M4 10v4h3l5 4V6L7 10zM16 9a4 4 0 0 1 0 6m2-9a8 8 0 0 1 0 12\"/>","wallet":"<rect x=\"3\" y=\"6\" width=\"18\" height=\"14\" rx=\"2\"/><path d=\"M3 10h18M16 14h2\"/>","web":"<circle cx=\"12\" cy=\"12\" r=\"3\"/><path d=\"M12 9V3m0 18v-6M9 12H3m18 0h-6M9.5 9.5 5 5m14 14-4.5-4.5M14.5 9.5 19 5M5 19l4.5-4.5\"/>","wifi":"<path d=\"M2 8a15 15 0 0 1 20 0M5 12a10 10 0 0 1 14 0m-11 4a5 5 0 0 1 8 0M12 20h.01\"/>","windows":"<path d=\"m3 6 8-1v7H3zm9-1 9-2v10h-9zM3 13h8v7l-8-1zm9 0h9v10l-9-2z\"/>","wrench":"<path d=\"M14 4a5 5 0 0 0-6 6l-5 5a2 2 0 0 0 3 3l5-5a5 5 0 0 0 6-6l-3 3-3-3z\"/>","x-circle":"<circle cx=\"12\" cy=\"12\" r=\"9\"/><path d=\"m9 9 6 6m0-6-6 6\"/>","zap":"<path d=\"M13 2 4 14h7l-1 8 9-12h-7z\"/>"});
const ICON_NAMES = Object.freeze(["alert","apple","archive","arrow-down","arrow-left","arrow-right","arrow-up","ban","beaker","book","brain","brand-logo","brush","building","bulb","calculator","calendar","camera","cd","chart","chat","check","check-circle","circle","clipboard","close","coffee","compass","database","disk","download","edit","file","file-plus","file-text","fire","folder","folder-open","gamepad","globe","hash","help","hexagon","image","key","laptop","layers","link","linux","lock","mail","maximize","minimize","monitor","mouse","network","package","palette","panel-left","panel-right","pin","play","plug","plus","plus-circle","pointer","puzzle","recycle","redo","refresh","repeat","robot","rocket","ruler","satellite","save","search","settings","shield","sliders","sparkle","spider","spinner","square","star","sync","tag","target","thread","thumb","toggle","toolbox","trash","triangle","trophy","undo","upload","user","users","volume","wallet","web","wifi","windows","wrench","x-circle","zap"]);
const __default_export = { TONES, ALIASES, EMOJI_MAP, ICONS, ICON_NAMES };
__e.default = __default_export;
__e.TONES = TONES;
__e.ALIASES = ALIASES;
__e.EMOJI_MAP = EMOJI_MAP;
__e.ICONS = ICONS;
__e.ICON_NAMES = ICON_NAMES;
return __e;
})());

__registry.set("face/shared/download.js", (() => {
'use strict';
const __e = {};
function downloadBlob(blob, filename = 'download') {
    return new Promise((resolve, reject) => {
        try {
            const url = URL.createObjectURL(blob);
            const a = document.createElement('a');
            a.href = url;
            a.download = filename;
            document.body.appendChild(a);
            a.click();
            document.body.removeChild(a);
            setTimeout(() => {
                URL.revokeObjectURL(url);
                resolve();
            }, 1000);
        } catch (e) {
            reject(e);
        }
    });
}

function downloadText(text, filename = 'download.txt', mime = 'text/plain;charset=utf-8') {
    const blob = new Blob([text], { type: mime });
    return downloadBlob(blob, filename);
}

function downloadJson(obj, filename = 'download.json') {
    let text;
    try {
        text = JSON.stringify(obj, null, 2);
    } catch (e) {
        return Promise.reject(new Error('JSON 序列化失败：' + e.message));
    }
    return downloadText(text, filename, 'application/json;charset=utf-8');
}

function escapeCsvCell(v) {
    if (v == null) return '';
    let s = String(v);
    if (s.includes(',') || s.includes('"') || s.includes('\n') || s.includes('\r')) {
        s = '"' + s.replace(/"/g, '""') + '"';
    }
    return s;
}

function downloadCsv(rows, filename = 'download.csv', headers = null) {
    if (!Array.isArray(rows) || rows.length === 0) {
        return Promise.reject(new Error('无数据可导出'));
    }
    let columns = headers;
    if (!columns) {
        if (Array.isArray(rows[0])) {
            columns = rows[0].map((_, i) => ({ key: i, title: String(i + 1) }));
        } else {
            columns = Object.keys(rows[0]).map(k => ({ key: k, title: k }));
        }
    }
    const lines = [];
    lines.push(columns.map(c => escapeCsvCell(c.title)).join(','));
    rows.forEach(row => {
        if (Array.isArray(row)) {
            lines.push(row.map(escapeCsvCell).join(','));
        } else {
            lines.push(columns.map(c => escapeCsvCell(row[c.key])).join(','));
        }
    });
    const text = '\uFEFF' + lines.join('\r\n');
    return downloadText(text, filename, 'text/csv;charset=utf-8');
}

function downloadExcel(rows, filename = 'download.csv', headers = null) {
    if (!filename.endsWith('.csv')) {
        filename = filename.replace(/\.xlsx?$/, '') + '.csv';
    }
    return downloadCsv(rows, filename, headers);
}

function downloadUrl(url) {
    return new Promise((resolve, reject) => {
        try {
            const a = document.createElement('a');
            a.href = url;
            a.target = '_blank';
            a.rel = 'noopener';
            document.body.appendChild(a);
            a.click();
            document.body.removeChild(a);
            setTimeout(resolve, 500);
        } catch (e) {
            reject(e);
        }
    });
}

async function downloadResponse(response, fallbackName = 'download') {
    if (!response.ok) {
        throw new Error('HTTP ' + response.status + ' ' + response.statusText);
    }
    const disposition = response.headers.get('content-disposition') || '';
    let filename = fallbackName;
    const m1 = disposition.match(/filename\*=UTF-8''([^;]+)/i);
    const m2 = disposition.match(/filename="?([^";]+)"?/i);
    if (m1 && m1[1]) {
        try { filename = decodeURIComponent(m1[1]); } catch (e) { filename = m1[1]; }
    } else if (m2 && m2[1]) {
        filename = m2[1];
    }
    const blob = await response.blob();
    return downloadBlob(blob, filename);
}
__e.downloadBlob = downloadBlob;
__e.downloadText = downloadText;
__e.downloadJson = downloadJson;
__e.downloadCsv = downloadCsv;
__e.downloadExcel = downloadExcel;
__e.downloadUrl = downloadUrl;
__e.downloadResponse = downloadResponse;
return __e;
})());

__registry.set("face/shared/message.js", (() => {
'use strict';
const __e = {};
const MESSAGE_TYPES = {
    info: 'var(--ui-highlight)',
    success: 'var(--ui-success)',
    warning: 'var(--ui-warn)',
    error: 'var(--ui-danger)'
};

function ensureContainer(id, cssText) {
    let c = document.getElementById(id);
    if (!c) {
        c = document.createElement('div');
        c.id = id;
        c.style.cssText = cssText;
        document.body.appendChild(c);
    }
    return c;
}

function autoRemove(el, duration) {
    setTimeout(() => {
        el.style.transition = 'opacity .3s';
        el.style.opacity = 0;
        setTimeout(() => el.remove(), 300);
    }, duration);
}

const Message = {
    show(text, type = 'info', duration = 3000) {
        const c = ensureContainer('__sv_msg__',
            'position:fixed;top:20px;left:50%;transform:translateX(-50%);z-index:99999;' +
            'display:flex;flex-direction:column;gap:8px;align-items:center;pointer-events:none');
        const el = document.createElement('div');
        el.textContent = text;
        el.style.cssText =
            'padding:10px 18px;border-radius:var(--ui-radius-sm);color:var(--ui-ink);font-size:var(--fs-sm);' +
            'background:var(--ui-surface);border:1px solid ' + (MESSAGE_TYPES[type] || MESSAGE_TYPES.info) + ';' +
            'box-shadow:var(--ui-shadow);pointer-events:auto;';
        c.appendChild(el);
        autoRemove(el, duration);
    },
    info(t, d) { this.show(t, 'info', d); },
    success(t, d) { this.show(t, 'success', d); },
    warning(t, d) { this.show(t, 'warning', d); },
    error(t, d) { this.show(t, 'error', d); }
};

const Notification = {
    show({ title, message, type = 'info', duration = 4000 } = {}) {
        const c = ensureContainer('__sv_notify__',
            'position:fixed;top:20px;right:20px;z-index:99999;display:flex;flex-direction:column;gap:8px');
        const el = document.createElement('div');
        el.innerHTML =
            '<div style="font-weight:600;margin-bottom:4px;">' + (title || '') + '</div>' +
            '<div style="font-size:13px;opacity:.9;">' + (message || '') + '</div>';
        el.style.cssText =
            'padding:12px 18px;border-radius:var(--ui-radius);color:var(--ui-ink);min-width:260px;' +
            'background:var(--ui-surface);border:1px solid ' + (MESSAGE_TYPES[type] || MESSAGE_TYPES.info) + ';' +
            'box-shadow:var(--ui-shadow);';
        c.appendChild(el);
        autoRemove(el, duration);
    }
};


function toast(msg, type = 'info', duration = 2500) {
    Message.show(msg, type, duration);
}
__e.Message = Message;
__e.Notification = Notification;
__e.toast = toast;
return __e;
})());

__registry.set("face/shared/misc.js", (() => {
'use strict';
const __e = {};
function escapeHtml(s) {
    if (s == null) return '';
    return String(s).replace(/[&<>"']/g, m => ({
        '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'
    }[m]));
}

function escapeAttr(s) { return escapeHtml(s); }

let _uid = 0;
function uid(prefix = 'id') {
    return prefix + '_' + Date.now().toString(36) + '_' + (++_uid);
}

function debounce(fn, wait = 300) {
    let t = null;
    return function (...args) {
        clearTimeout(t);
        t = setTimeout(() => fn.apply(this, args), wait);
    };
}

function throttle(fn, wait = 200) {
    let last = 0, timer = null;
    return function (...args) {
        const now = Date.now();
        const remain = wait - (now - last);
        if (remain <= 0) {
            if (timer) { clearTimeout(timer); timer = null; }
            last = now;
            fn.apply(this, args);
        } else if (!timer) {
            timer = setTimeout(() => {
                last = Date.now();
                timer = null;
                fn.apply(this, args);
            }, remain);
        }
    };
}

async function copyText(text) {
    try {
        if (navigator.clipboard && navigator.clipboard.writeText) {
            await navigator.clipboard.writeText(text);
            return true;
        }
    } catch (e) {  }
    try {
        const ta = document.createElement('textarea');
        ta.value = text;
        ta.style.cssText = 'position:fixed;left:-9999px;top:0;';
        document.body.appendChild(ta);
        ta.select();
        const ok = document.execCommand('copy');
        document.body.removeChild(ta);
        return ok;
    } catch (e) { return false; }
}

function humanSize(bytes) {
    if (bytes == null || bytes < 0) return '-';
    if (bytes < 1024) return bytes + ' B';
    if (bytes < 1024 * 1024) return (bytes / 1024).toFixed(1) + ' KB';
    if (bytes < 1024 * 1024 * 1024) return (bytes / 1024 / 1024).toFixed(1) + ' MB';
    return (bytes / 1024 / 1024 / 1024).toFixed(2) + ' GB';
}

function truncate(s, n = 60) {
    if (!s) return '';
    return s.length > n ? s.slice(0, n) + '…' : s;
}
__e.escapeHtml = escapeHtml;
__e.escapeAttr = escapeAttr;
__e.uid = uid;
__e.debounce = debounce;
__e.throttle = throttle;
__e.copyText = copyText;
__e.humanSize = humanSize;
__e.truncate = truncate;
return __e;
})());

__registry.set("face/shared/file.js", (() => {
'use strict';
const __e = {};
function validateFiles(files, opts = {}) {
    const { accept = '', maxSize = 0, multiple = false } = opts;
    let list = Array.from(files || []);
    if (!multiple) list = list.slice(0, 1);

    const patterns = accept
        ? String(accept).split(',').map(s => s.trim()).filter(Boolean)
        : [];

    const valid = [];
    const errors = [];
    list.forEach(f => {
        if (maxSize && f.size > maxSize) {
            errors.push({ file: f, message: '文件过大' });
            return;
        }
        if (patterns.length) {
            const match = patterns.some(p => {
                if (p.startsWith('.')) return f.name.toLowerCase().endsWith(p.toLowerCase());
                return f.type === p;
            });
            if (!match) {
                errors.push({ file: f, message: '文件类型不匹配' });
                return;
            }
        }
        valid.push(f);
    });
    return { valid, errors };
}
__e.validateFiles = validateFiles;
return __e;
})());

__registry.set("face/shared/index.js", (() => {
'use strict';
const __e = {};
Object.assign(__e, __mod("face/shared/download.js"));
Object.assign(__e, __mod("face/shared/message.js"));
Object.assign(__e, __mod("face/shared/misc.js"));
Object.assign(__e, __mod("face/shared/compile.js"));
Object.assign(__e, __mod("face/shared/file.js"));

return __e;
})());

__registry.set("face/shared/http.js", (() => {
'use strict';
const __e = {};
const { downloadBlob } = __mod("face/shared/download.js");

function getContextPath() {
    if (typeof window === 'undefined' || !window.location) return '';
    const parts = (window.location.pathname || '').split('/');
    return (parts.length > 1 && parts[1]) ? '/' + parts[1] : '';
}
const CONTEXT_PATH = getContextPath();

function apiUrl(path) {
    return CONTEXT_PATH + (path.startsWith('/') ? path : '/' + path);
}

class HttpError extends Error {
    constructor(message, status, body) {
        super(message);
        this.status = status;
        this.body = body;
    }
}

async function handle(resp) {
    const ct = resp.headers.get('content-type') || '';
    let data;
    if (ct.includes('application/json')) {
        data = await resp.json();
    } else {
        data = await resp.text();
    }
    if (!resp.ok) {
        const msg = (data && typeof data === 'object' && data.error)
            ? data.error : `HTTP ${resp.status} ${resp.statusText}`;
        throw new HttpError(msg, resp.status, data);
    }
    return data;
}

async function get(path, params) {
    let url = apiUrl(path);
    if (params) {
        const qs = new URLSearchParams(params).toString();
        url += (url.includes('?') ? '&' : '?') + qs;
    }
    return handle(await fetch(url, { cache: 'no-store' }));
}

async function post(path, body, opts = {}) {
    const headers = { 'Content-Type': 'application/json; charset=UTF-8', ...(opts.headers || {}) };
    return handle(await fetch(apiUrl(path), {
        method: 'POST',
        headers,
        body: body == null ? undefined : JSON.stringify(body)
    }));
}

async function postForm(path, formData) {
    return handle(await fetch(apiUrl(path), { method: 'POST', body: formData }));
}

async function downloadFile(path, filename) {
    const resp = await fetch(apiUrl(path));
    if (!resp.ok) throw new HttpError('下载失败', resp.status);
    const blob = await resp.blob();
    return downloadBlob(blob, filename || 'download');
}

class Poller {
    constructor(fn, interval = 2000) {
        this.fn = fn;
        this.interval = interval;
        this.timer = null;
        this.running = false;
    }
    start() {
        if (this.running) return;
        this.running = true;
        const tick = async () => {
            if (!this.running) return;
            try { await this.fn(); }
            catch (e) { console.warn('[Poller] 轮询异常', e); }
            if (this.running) this.timer = setTimeout(tick, this.interval);
        };
        tick();
    }
    stop() {
        this.running = false;
        if (this.timer) { clearTimeout(this.timer); this.timer = null; }
    }
    setInterval(ms) { this.interval = ms; }
}
__e.getContextPath = getContextPath;
__e.CONTEXT_PATH = CONTEXT_PATH;
__e.apiUrl = apiUrl;
__e.HttpError = HttpError;
__e.get = get;
__e.post = post;
__e.postForm = postForm;
__e.downloadFile = downloadFile;
__e.Poller = Poller;
return __e;
})());

__registry.set("face/utils/index.js", (() => {
'use strict';
const __e = {};
const { escapeHtml: escapeHtml, escapeAttr: escapeAttr, uid: uid, debounce: debounce, throttle: throttle, copyText: copyText, humanSize: humanSize, truncate: truncate } = __mod("face/shared/misc.js");

const { toast: toast, Message: Message, Notification: Notification } = __mod("face/shared/message.js");
const { downloadBlob: downloadBlob, downloadText: downloadText, downloadJson: downloadJson, downloadCsv: downloadCsv, downloadResponse: downloadResponse } = __mod("face/shared/download.js");



function humanDuration(ms) {
    if (ms == null) return '-';
    if (ms < 1000) return ms + ' ms';
    const s = Math.floor(ms / 1000);
    if (s < 60) return s + ' s';
    const m = Math.floor(s / 60);
    if (m < 60) return m + 'm ' + (s % 60) + 's';
    const h = Math.floor(m / 60);
    return h + 'h ' + (m % 60) + 'm';
}

function fmtTime(t) {
    if (!t) return '-';
    try { return new Date(t).toLocaleString('zh-CN'); } catch (e) { return String(t); }
}

function fmtTimeShort(t) {
    if (!t) return '-';
    try { return new Date(t).toLocaleTimeString('zh-CN'); } catch (e) { return String(t); }
}

function truncatePath(p, n = 60) {
    if (!p) return '';
    return p.length > n ? '…' + p.slice(-(n - 3)) : p;
}

function $ (sel, ctx = document) { return ctx.querySelector(sel); }
function $$ (sel, ctx = document) { return Array.from(ctx.querySelectorAll(sel)); }

function el(tag, attrs = {}, children = []) {
    const e = document.createElement(tag);
    Object.entries(attrs).forEach(([k, v]) => {
        if (k === 'class') e.className = v;
        else if (k === 'style' && typeof v === 'object') Object.assign(e.style, v);
        else if (k.startsWith('on') && typeof v === 'function') e.addEventListener(k.slice(2).toLowerCase(), v);
        else if (v != null) e.setAttribute(k, v);
    });
    children.forEach(c => {
        if (c == null) return;
        e.appendChild(typeof c === 'string' ? document.createTextNode(c) : c);
    });
    return e;
}

function ready(fn) {
    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', fn, { once: true });
    } else {
        fn();
    }
}

function prettyJson(v) {
    try {
        if (typeof v === 'string') return JSON.stringify(JSON.parse(v), null, 2);
        return JSON.stringify(v, null, 2);
    } catch (e) { return String(v); }
}

function safeJson(str, fallback = null) {
    try { return JSON.parse(str); } catch (e) { return fallback; }
}

function groupBy(arr, keyFn) {
    const r = {};
    (arr || []).forEach(item => {
        const k = typeof keyFn === 'function' ? keyFn(item) : item[keyFn];
        (r[k] = r[k] || []).push(item);
    });
    return r;
}

function sortBy(arr, keyFn, dir = 'asc') {
    return (arr || []).slice().sort((a, b) => {
        const va = typeof keyFn === 'function' ? keyFn(a) : a[keyFn];
        const vb = typeof keyFn === 'function' ? keyFn(b) : b[keyFn];
        if (va === vb) return 0;
        return (va > vb ? 1 : -1) * (dir === 'desc' ? -1 : 1);
    });
}

function download(content, filename, mime = 'text/plain;charset=utf-8') {
    return downloadText(content, filename, mime);
}
__e.escapeHtml = escapeHtml;
__e.escapeAttr = escapeAttr;
__e.uid = uid;
__e.debounce = debounce;
__e.throttle = throttle;
__e.copyText = copyText;
__e.humanSize = humanSize;
__e.truncate = truncate;
__e.toast = toast;
__e.Message = Message;
__e.Notification = Notification;
__e.downloadBlob = downloadBlob;
__e.downloadText = downloadText;
__e.downloadJson = downloadJson;
__e.downloadCsv = downloadCsv;
__e.downloadResponse = downloadResponse;
__e.humanDuration = humanDuration;
__e.fmtTime = fmtTime;
__e.fmtTimeShort = fmtTimeShort;
__e.truncatePath = truncatePath;
__e.$ = $;
__e.$$ = $$;
__e.el = el;
__e.ready = ready;
__e.prettyJson = prettyJson;
__e.safeJson = safeJson;
__e.groupBy = groupBy;
__e.sortBy = sortBy;
__e.download = download;
return __e;
})());

__registry.set("face/utils/bus.js", (() => {
'use strict';
const __e = {};
class EventBus {
    constructor() {
        this._events = new Map();
    }

    on(name, fn) {
        if (typeof fn !== 'function') {
            console.warn('[bus] handler 必须是函数');
            return () => {};
        }
        if (!this._events.has(name)) {
            this._events.set(name, new Set());
        }
        this._events.get(name).add(fn);
        return () => this.off(name, fn);
    }

    once(name, fn) {
        const wrapper = (payload) => {
            this.off(name, wrapper);
            try {
                fn(payload);
            } catch (e) {
                console.error('[bus] once handler error:', e);
            }
        };
        return this.on(name, wrapper);
    }

    off(name, fn) {
        if (!this._events.has(name)) return;
        if (!fn) {
            this._events.delete(name);
            return;
        }
        this._events.get(name).delete(fn);
        if (this._events.get(name).size === 0) {
            this._events.delete(name);
        }
    }

    emit(name, payload) {
        if (!this._events.has(name)) return;
        const handlers = Array.from(this._events.get(name));
        handlers.forEach(fn => {
            try {
                fn(payload);
            } catch (e) {
                console.error('[bus] handler error:', e);
            }
        });
    }

    clear(name) {
        if (name) {
            this._events.delete(name);
        } else {
            this._events.clear();
        }
    }

    listeners(name) {
        return this._events.has(name) ? this._events.get(name).size : 0;
    }
}

const bus = new EventBus();
__e.bus = bus;
__e.default = bus; __e.bus = bus;
return __e;
})());

__registry.set("face/utils/download.js", (() => {
'use strict';
const __e = {};
const { downloadBlob: downloadBlob, downloadText: downloadText, downloadJson: downloadJson, downloadCsv: downloadCsv, downloadExcel: downloadExcel, downloadUrl: downloadUrl, downloadResponse: downloadResponse } = __mod("face/shared/download.js");
__e.downloadBlob = downloadBlob;
__e.downloadText = downloadText;
__e.downloadJson = downloadJson;
__e.downloadCsv = downloadCsv;
__e.downloadExcel = downloadExcel;
__e.downloadUrl = downloadUrl;
__e.downloadResponse = downloadResponse;
return __e;
})());

__registry.set("face/utils/http.js", (() => {
'use strict';
const __e = {};
const { downloadBlob } = __mod("face/shared/download.js");

function getContextPath() {
    if (typeof window === 'undefined' || !window.location) return '';
    const parts = (window.location.pathname || '').split('/');
    return (parts.length > 1 && parts[1]) ? '/' + parts[1] : '';
}
const CONTEXT_PATH = getContextPath();

function apiUrl(path) {
    return CONTEXT_PATH + (path.startsWith('/') ? path : '/' + path);
}

class HttpError extends Error {
    constructor(message, status, body) {
        super(message);
        this.status = status;
        this.body = body;
    }
}

async function handle(resp) {
    const ct = resp.headers.get('content-type') || '';
    let data;
    if (ct.includes('application/json')) {
        data = await resp.json();
    } else {
        data = await resp.text();
    }
    if (!resp.ok) {
        const msg = (data && typeof data === 'object' && data.error)
            ? data.error : `HTTP ${resp.status} ${resp.statusText}`;
        throw new HttpError(msg, resp.status, data);
    }
    return data;
}

async function get(path, params) {
    let url = apiUrl(path);
    if (params) {
        const qs = new URLSearchParams(params).toString();
        url += (url.includes('?') ? '&' : '?') + qs;
    }
    return handle(await fetch(url, { cache: 'no-store' }));
}

async function post(path, body, opts = {}) {
    const headers = { 'Content-Type': 'application/json; charset=UTF-8', ...(opts.headers || {}) };
    return handle(await fetch(apiUrl(path), {
        method: 'POST',
        headers,
        body: body == null ? undefined : JSON.stringify(body)
    }));
}

async function postForm(path, formData) {
    return handle(await fetch(apiUrl(path), { method: 'POST', body: formData }));
}

async function downloadFile(path, filename) {
    const resp = await fetch(apiUrl(path));
    if (!resp.ok) throw new HttpError('下载失败', resp.status);
    const blob = await resp.blob();
    return downloadBlob(blob, filename || 'download');
}

class Poller {
    constructor(fn, interval = 2000) {
        this.fn = fn;
        this.interval = interval;
        this.timer = null;
        this.running = false;
    }
    start() {
        if (this.running) return;
        this.running = true;
        const tick = async () => {
            if (!this.running) return;
            try { await this.fn(); }
            catch (e) { console.warn('[Poller] 轮询异常', e); }
            if (this.running) this.timer = setTimeout(tick, this.interval);
        };
        tick();
    }
    stop() {
        this.running = false;
        if (this.timer) { clearTimeout(this.timer); this.timer = null; }
    }
    setInterval(ms) { this.interval = ms; }
}
__e.getContextPath = getContextPath;
__e.CONTEXT_PATH = CONTEXT_PATH;
__e.apiUrl = apiUrl;
__e.HttpError = HttpError;
__e.get = get;
__e.post = post;
__e.postForm = postForm;
__e.downloadFile = downloadFile;
__e.Poller = Poller;
return __e;
})());

__registry.set("face/ui/base.js", (() => {
'use strict';
const __e = {};
const { resolveIcon } = __mod("face/core/icons.js");

const UiButton = {
    name: 'ui-button',
    props: { type: { type: String, default: 'default' }, size: { type: String, default: 'default' }, disabled: Boolean, loading: Boolean, block: Boolean },
    template: `<button class="sv-btn" :class="['sv-btn-'+type,'sv-btn-'+size,block?'sv-btn-block':'',disabled||loading?'sv-btn-disabled':'']" :disabled="disabled||loading" @click="$emit('click', $event)"><ui-icon v-if="loading" name="spinner" class="sv-btn-loading"></ui-icon><slot></slot></button>`,
    style: `.sv-btn{display:inline-flex;align-items:center;justify-content:center;gap:6px;padding:6px 16px;border-radius:8px;border:1px solid var(--ui-border);background:var(--ui-surface);color:var(--ui-ink);cursor:pointer;font-size:14px;transition:.15s;font-family:inherit}
.sv-btn:hover{border-color:var(--ui-highlight);color:var(--ui-ink)}
.sv-btn-primary{background:var(--ui-highlight);color:var(--ui-surface);border-color:var(--ui-highlight)}.sv-btn-primary:hover{background:var(--ui-highlight);color:var(--ui-surface)}
.sv-btn-success{background:var(--ui-success);color:var(--ui-surface);border-color:var(--ui-success)}
.sv-btn-danger{background:var(--ui-danger);color:var(--ui-surface);border-color:var(--ui-danger)}
.sv-btn-warning{background:var(--ui-warn);color:var(--ui-surface);border-color:var(--ui-warn)}
.sv-btn-text{border:none;background:transparent;color:var(--ui-ink);padding:2px 6px}
.sv-btn-small{padding:2px 10px;font-size:12px}.sv-btn-large{padding:10px 24px;font-size:16px}
.sv-btn-block{width:100%}.sv-btn-disabled{opacity:.55;cursor:not-allowed}
.sv-btn-loading{display:inline-block;animation:sv-spin 1s linear infinite}
@keyframes sv-spin{to{transform:rotate(360deg)}}`
};

const UiIcon = {
    name: 'ui-icon',
    props: { name: { type: String, default: 'star' }, size: { type: Number, default: 16 }, color: { type: String, default: 'inherit' }, tone: { type: String, default: '' } },
    computed: { svg() { return resolveIcon(this.name, this.tone || this.color); } },
    template: `<span class="sv-icon" :style="{width:size+'px',height:size+'px',color:color==='inherit'?'':color}" v-html="svg"></span>`,
    style: `.sv-icon{display:inline-flex;align-items:center;justify-content:center;flex:0 0 auto;line-height:1;vertical-align:-.18em}.sv-icon svg{width:100%;height:100%;display:block}`
};

const UiLink = {
    name: 'ui-link',
    props: { type: { type: String, default: 'default' }, href: { type: String, default: '#' }, underline: Boolean, disabled: Boolean },
    template: `<a class="sv-link" :class="['sv-link-'+type,underline?'sv-link-u':'',disabled?'sv-link-disabled':'']" :href="href" @click="$emit('click', $event)"><slot></slot></a>`,
    style: `.sv-link{color:var(--ui-ink);cursor:pointer;text-decoration:none}.sv-link:hover{opacity:.8}
.sv-link-u{text-decoration:underline}.sv-link-danger{color:var(--ui-danger)}.sv-link-success{color:var(--ui-success)}
.sv-link-disabled{opacity:.5;cursor:not-allowed;pointer-events:none}`
};

const UiDivider = {
    name: 'ui-divider',
    props: { direction: { type: String, default: 'horizontal' }, dashed: Boolean, contentPosition: { type: String, default: 'center' } },
    template: `<div class="sv-divider" :class="['sv-divider-'+direction,dashed?'sv-divider-dashed':'','sv-divider-'+contentPosition]"><span class="sv-divider-inner"><slot></slot></span></div>`,
    style: `.sv-divider-horizontal{display:flex;align-items:center;margin:16px 0;color:var(--ui-muted);font-size:12px}
.sv-divider-horizontal::before,.sv-divider-horizontal::after{content:'';flex:1;border-top:1px solid var(--ui-border)}
.sv-divider-horizontal .sv-divider-inner{padding:0 12px}
.sv-divider-horizontal.sv-divider-left::before{max-width:60px}.sv-divider-horizontal.sv-divider-right::after{max-width:60px}
.sv-divider-dashed::before,.sv-divider-dashed::after{border-style:dashed}
.sv-divider-vertical{display:inline-block;width:1px;height:1em;background:var(--ui-border);margin:0 8px;vertical-align:middle}
.sv-divider-vertical .sv-divider-inner{display:none}`
};

const UiTag = {
    name: 'ui-tag',
    props: { type: { type: String, default: 'default' }, closable: Boolean },
    template: `<span class="sv-tag" :class="['sv-tag-'+type]"><slot></slot><span v-if="closable" class="sv-tag-x" @click="$emit('close', $event)"><ui-icon name="close" :size="12"></ui-icon></span></span>`,
    style: `.sv-tag{display:inline-flex;align-items:center;padding:1px 10px;border-radius:10px;font-size:12px;margin:2px}
.sv-tag-default{background:rgba(var(--ui-highlight-rgb),.1);color:var(--ui-ink);border:1px solid rgba(var(--ui-highlight-rgb),.3)}
.sv-tag-success{background:var(--ui-success-soft);color:var(--ui-success)}.sv-tag-warning{background:var(--ui-warn-soft);color:var(--ui-warn)}
.sv-tag-danger{background:var(--ui-danger-soft);color:var(--ui-danger)}.sv-tag-info{background:var(--ui-border);color:var(--ui-muted)}
.sv-tag-x{margin-left:4px;cursor:pointer;display:inline-flex;align-items:center}`
};

const UiBadge = {
    name: 'ui-badge',
    props: { value: [String, Number], max: { type: Number, default: 99 }, isDot: Boolean, hidden: Boolean, type: { type: String, default: 'danger' } },
    template: `<span class="sv-badge-wrap"><slot></slot><span v-if="!hidden" class="sv-badge" :class="['sv-badge-'+type,isDot?'sv-badge-dot':'']">{{isDot?'':(typeof value==='number'&&value>max?max+'+':value)}}</span></span>`,
    style: `.sv-badge-wrap{position:relative;display:inline-flex}
.sv-badge{position:absolute;top:-6px;right:-10px;min-width:16px;height:16px;padding:0 4px;border-radius:8px;background:var(--ui-bg);color:var(--ui-ink);border:1px solid var(--ui-danger);font-size:10px;line-height:14px;text-align:center}
.sv-badge-dot{min-width:8px;width:8px;height:8px;padding:0;top:-4px;right:-4px;border-radius:50%;border:0;background:var(--ui-danger)}
.sv-badge-success{border-color:var(--ui-success)}.sv-badge-success.sv-badge-dot{background:var(--ui-success)}.sv-badge-warning{border-color:var(--ui-warn)}.sv-badge-warning.sv-badge-dot{background:var(--ui-warn)}.sv-badge-info{border-color:var(--ui-muted)}.sv-badge-info.sv-badge-dot{background:var(--ui-muted)}`
};
__e.UiButton = UiButton;
__e.UiIcon = UiIcon;
__e.UiLink = UiLink;
__e.UiDivider = UiDivider;
__e.UiTag = UiTag;
__e.UiBadge = UiBadge;
return __e;
})());

__registry.set("face/ui/layout.js", (() => {
'use strict';
const __e = {};
const UiRow = {
    name: 'ui-row',
    props: { gutter: { type: Number, default: 0 }, justify: { type: String, default: 'start' }, align: { type: String, default: 'top' } },
    template: `<div class="sv-row" :style="{gap:gutter+'px'}" :class="'sv-row-'+justify+' sv-row-'+align"><slot></slot></div>`,
    style: `.sv-row{display:flex;flex-wrap:wrap}
.sv-row-start{justify-content:flex-start}.sv-row-end{justify-content:flex-end}.sv-row-center{justify-content:center}
.sv-row-between{justify-content:space-between}.sv-row-around{justify-content:space-around}
.sv-row-top{align-items:flex-start}.sv-row-middle{align-items:center}.sv-row-bottom{align-items:flex-end}`
};

const UiCol = {
    name: 'ui-col',
    props: { span: { type: [Number, String], default: 24 }, offset: { type: Number, default: 0 } },
    template: `<div class="sv-col" :style="{width:(span/24*100)+'%',marginLeft:(offset/24*100)+'%'}"><slot></slot></div>`,
    style: `.sv-col{box-sizing:border-box;padding:0 4px}`
};

const UiSpace = {
    name: 'ui-space',
    props: { direction: { type: String, default: 'horizontal' }, size: { type: Number, default: 8 }, align: { type: String, default: 'center' }, wrap: Boolean },
    template: `<div class="sv-space" :style="{flexDirection:direction==='vertical'?'column':'row',gap:size+'px',flexWrap:wrap?'wrap':'nowrap',alignItems:align==='center'?'center':'flex-start'}"><slot></slot></div>`,
    style: `.sv-space{display:inline-flex;align-items:center}`
};

const UiAffix = {
    name: 'ui-affix',
    props: { offsetTop: { type: Number, default: 0 } },
    data() { return { fixed: false }; },
    template: `<div class="sv-affix" :style="fixed?{position:'fixed',top:offsetTop+'px',zIndex:100}:{}"><slot></slot></div>`,
    mounted() {
        const el = this.$el;
        const h = () => { this.fixed = el.getBoundingClientRect().top < this.offsetTop; };
        window.addEventListener('scroll', h, { passive: true });
        this._h = h;
    },
    beforeDestroy() { window.removeEventListener('scroll', this._h); },
    style: `.sv-affix{transition:.15s}`
};





















const UiSplitPane = {
    name: 'ui-split-pane',
    props: {
        direction: { type: String, default: 'horizontal' },
        defaultSize: { type: Number, default: 260 },
        minSize: { type: Number, default: 100 },
        maxSize: { type: Number, default: 0 },
        firstFlex: { type: Boolean, default: false },
        secondFlex: { type: Boolean, default: true }
    },
    data() {
        return { size: this.defaultSize };
    },
    computed: {
        isHorizontal() { return this.direction === 'horizontal'; },
        firstStyle() {
            if (this.firstFlex) return {};
            const s = {};
            if (this.isHorizontal) {
                s.width = this.size + 'px';
                s.flexShrink = 0;
            } else {
                s.height = this.size + 'px';
                s.flexShrink = 0;
            }
            return s;
        },
        secondStyle() {
            if (this.secondFlex) return { flex: 1, minWidth: 0, minHeight: 0 };
            return { flexShrink: 0 };
        }
    },
    watch: {
        defaultSize(v) { this.size = v; }
    },
    methods: {
        onMouseDown(e) {
            if (e.button !== 0) return;
            e.preventDefault();
            const that = this;
            const startPos = this.isHorizontal ? e.clientX : e.clientY;
            const startSize = this.size;

            const onMove = (ev) => {
                const cur = that.isHorizontal ? ev.clientX : ev.clientY;
                let next = startSize + (cur - startPos);
                if (next < that.minSize) next = that.minSize;
                if (that.maxSize > 0 && next > that.maxSize) next = that.maxSize;
                that.size = next;
                that.$emit('resize', next);
            };
            const onUp = () => {
                document.removeEventListener('mousemove', onMove);
                document.removeEventListener('mouseup', onUp);
                document.body.style.cursor = '';
                document.body.style.userSelect = '';
            };
            document.addEventListener('mousemove', onMove);
            document.addEventListener('mouseup', onUp);
            document.body.style.cursor = this.isHorizontal ? 'col-resize' : 'row-resize';
            document.body.style.userSelect = 'none';
        }
    },
    template: `
        <div class="sv-split" :class="isHorizontal ? 'sv-split-h' : 'sv-split-v'">
            <div class="sv-split-first" :style="firstStyle">
                <slot name="first"></slot>
            </div>
            <div class="sv-split-bar" @mousedown="onMouseDown">
                <div class="sv-split-bar-handle"></div>
            </div>
            <div class="sv-split-second" :style="secondStyle">
                <slot name="second"></slot>
            </div>
        </div>
    `,
    style: `
        .sv-split {
            display: flex;
            width: 100%;
            height: 100%;
            min-height: 0;
            overflow: hidden;
        }
        .sv-split-v { flex-direction: column; }
        .sv-split-first,
        .sv-split-second {
            overflow: auto;
            min-width: 0;
            min-height: 0;
            position: relative;
        }
        .sv-split-bar {
            flex-shrink: 0;
            position: relative;
            background: rgba(var(--ui-highlight-rgb),0.08);
            transition: background 0.15s;
        }
        .sv-split-h > .sv-split-bar {
            width: 6px;
            cursor: col-resize;
        }
        .sv-split-v > .sv-split-bar {
            height: 6px;
            cursor: row-resize;
        }
        .sv-split-bar:hover,
        .sv-split-bar:active {
            background: rgba(var(--ui-highlight-rgb),0.35);
        }
        .sv-split-bar-handle {
            position: absolute;
            top: 50%; left: 50%;
            transform: translate(-50%, -50%);
            background: rgba(var(--ui-highlight-rgb),0.35);
            border-radius: 2px;
            pointer-events: none;
        }
        .sv-split-h > .sv-split-bar > .sv-split-bar-handle {
            width: 2px; height: 24px;
        }
        .sv-split-v > .sv-split-bar > .sv-split-bar-handle {
            width: 24px; height: 2px;
        }
    `
};
__e.UiRow = UiRow;
__e.UiCol = UiCol;
__e.UiSpace = UiSpace;
__e.UiAffix = UiAffix;
__e.UiSplitPane = UiSplitPane;
return __e;
})());

__registry.set("face/ui/layout-advanced.js", (() => {
'use strict';
const __e = {};
const UiToolbar = {
    name: 'ui-toolbar',
    props: {
        title: { type: String, default: '' },
        icon: { type: String, default: '' },
        sticky: { type: Boolean, default: false }
    },
    template: `
    <div class="sv-toolbar" :class="{'sv-toolbar-sticky': sticky}">
        <div class="sv-toolbar-left" v-if="title || icon">
            <ui-icon v-if="icon" :name="icon" :size="16" class="sv-toolbar-icon"></ui-icon>
            <span v-if="title" class="sv-toolbar-title">{{title}}</span>
        </div>
        <div class="sv-toolbar-right"><slot></slot></div>
    </div>`,
    style: `
    .sv-toolbar{display:flex;align-items:center;justify-content:space-between;gap:12px;padding:10px 16px;background:rgba(255,255,255,.7);backdrop-filter:blur(16px);border:1px solid rgba(var(--ui-highlight-rgb),.2);border-radius:16px;flex-wrap:wrap}
    .sv-toolbar-sticky{position:sticky;top:0;z-index:50}
    .sv-toolbar-left{display:flex;align-items:center;gap:8px;font-weight:600;color:var(--ui-ink);font-size:15px}
    .sv-toolbar-icon{display:inline-flex;align-items:center}
    .sv-toolbar-right{display:flex;align-items:center;gap:8px;flex-wrap:wrap;margin-left:auto}
    `
};

const UiButtonGroup = {
    name: 'ui-button-group',
    props: { size: { type: String, default: 'default' } },
    template: `<div class="sv-btn-group" :class="'sv-btn-group-' + size"><slot></slot></div>`,
    style: `
    .sv-btn-group{display:inline-flex;align-items:center;gap:6px;flex-wrap:wrap}
    .sv-btn-group-small .sv-btn{padding:3px 10px;font-size:12px}
    .sv-btn-group-large .sv-btn{padding:10px 24px;font-size:16px}
    `
};







function initSplitter(container, opts = {}) {
    if (!container || container.__svSplitterInited) return () => {};
    const dir = opts.direction || 'horizontal';
    const minSize = opts.minSize || 100;
    const panes = container.querySelectorAll(':scope > .sv-splitter-pane');
    const bar = container.querySelector(':scope > .sv-splitter-bar');
    if (panes.length !== 2 || !bar) {
        console.warn('[initSplitter] 需要 2 个 .sv-splitter-pane 子元素和 1 个 .sv-splitter-bar');
        return () => {};
    }
    const [a, b] = panes;
    container.classList.add('sv-splitter');
    if (dir === 'vertical') container.classList.add('sv-splitter-v');

    let startPos = 0, startA = 0, startB = 0, dragging = false;

    const onMove = (e) => {
        if (!dragging) return;
        const cur = dir === 'horizontal' ? e.clientX : e.clientY;
        const delta = cur - startPos;
        let newA = startA + delta;
        let newB = startB - delta;
        const total = startA + startB;
        if (newA < minSize) { newA = minSize; newB = total - minSize; }
        if (newB < minSize) { newB = minSize; newA = total - minSize; }
        const ratio = newA / total;
        a.style.flex = '0 0 ' + (ratio * 100) + '%';
        b.style.flex = '1 1 0';
        if (typeof opts.onResize === 'function') opts.onResize(ratio);
    };

    const onUp = () => {
        dragging = false;
        bar.classList.remove('sv-splitter-bar-drag');
        document.removeEventListener('mousemove', onMove);
        document.removeEventListener('mouseup', onUp);
    };

    const onDown = (e) => {
        if (e.button !== 0) return;
        e.preventDefault();
        dragging = true;
        startPos = dir === 'horizontal' ? e.clientX : e.clientY;
        startA = dir === 'horizontal' ? a.offsetWidth : a.offsetHeight;
        startB = dir === 'horizontal' ? b.offsetWidth : b.offsetHeight;
        bar.classList.add('sv-splitter-bar-drag');
        document.addEventListener('mousemove', onMove);
        document.addEventListener('mouseup', onUp);
    };

    bar.addEventListener('mousedown', onDown);
    container.__svSplitterInited = true;

    
    if (!document.getElementById('sv-splitter-style')) {
        const st = document.createElement('style');
        st.id = 'sv-splitter-style';
        st.textContent = `
        .sv-splitter{display:flex;width:100%;height:100%;overflow:hidden}
        .sv-splitter-v{flex-direction:column}
        .sv-splitter-pane{overflow:auto;min-width:0;min-height:0}
        .sv-splitter-bar{flex-shrink:0;width:6px;cursor:col-resize;background:rgba(var(--ui-highlight-rgb),.08);transition:background .15s;position:relative}
        .sv-splitter-v > .sv-splitter-bar{width:100%;height:6px;cursor:row-resize}
        .sv-splitter-bar:hover,.sv-splitter-bar-drag{background:rgba(var(--ui-highlight-rgb),.35)}
        .sv-splitter-bar::after{content:'';position:absolute;top:50%;left:50%;transform:translate(-50%,-50%);width:2px;height:20px;background:rgba(var(--ui-highlight-rgb),.3);border-radius:2px}
        .sv-splitter-v > .sv-splitter-bar::after{width:20px;height:2px}
        `;
        document.head.appendChild(st);
    }

    return () => {
        bar.removeEventListener('mousedown', onDown);
        container.__svSplitterInited = false;
    };
}
__e.UiToolbar = UiToolbar;
__e.UiButtonGroup = UiButtonGroup;
__e.initSplitter = initSplitter;
return __e;
})());

__registry.set("face/ui/form.js", (() => {
'use strict';
const __e = {};
const { validateFiles } = __mod("face/shared/file.js");

const UiInput = {
    name: 'ui-input',
    props: { modelValue: [String, Number], placeholder: String, type: { type: String, default: 'text' }, disabled: Boolean, clearable: Boolean, size: { type: String, default: 'default' } },
    template: `<div class="sv-input-wrap" :class="['sv-input-'+size,disabled?'sv-input-disabled':'']"><input :value="modelValue" :placeholder="placeholder" :type="type" :disabled="disabled" @input="onInput" @change="onChange" class="sv-input"/><span v-if="clearable && modelValue" class="sv-input-clear" @click="clear"><ui-icon name="close" :size="13"></ui-icon></span></div>`,
    methods: {
        onInput(e) { this.$emit('update:modelValue', e.target.value); },
        onChange(e) { this.$emit('change', e.target.value); },
        clear() { this.$emit('update:modelValue', ''); }
    },
    style: `.sv-input-wrap{position:relative;display:inline-block;width:100%}
.sv-input{width:100%;padding:6px 12px;border:1px solid var(--ui-border);border-radius:6px;background:var(--ui-surface);font-size:14px;outline:none;transition:.15s;box-sizing:border-box}
.sv-input:focus{border-color:var(--ui-highlight);box-shadow:0 0 0 2px rgba(var(--ui-highlight-rgb),.15)}
.sv-input-clear{position:absolute;right:8px;top:50%;transform:translateY(-50%);cursor:pointer;color:var(--ui-muted);display:inline-flex;align-items:center}
.sv-input-small .sv-input{padding:2px 8px;font-size:12px}.sv-input-large .sv-input{padding:10px 16px;font-size:16px}
.sv-input-disabled .sv-input{background:var(--ui-bg);cursor:not-allowed}`
};

const UiTextarea = {
    name: 'ui-textarea',
    props: { modelValue: String, placeholder: String, rows: { type: Number, default: 3 }, disabled: Boolean },
    template: `<textarea class="sv-textarea" :value="modelValue" :placeholder="placeholder" :rows="rows" :disabled="disabled" @input="$emit('update:modelValue', $event.target.value)"></textarea>`,
    style: `.sv-textarea{width:100%;padding:8px 12px;border:1px solid var(--ui-border);border-radius:6px;background:var(--ui-surface);font-size:14px;outline:none;transition:.15s;font-family:inherit;resize:vertical;box-sizing:border-box}
.sv-textarea:focus{border-color:var(--ui-highlight);box-shadow:0 0 0 2px rgba(var(--ui-highlight-rgb),.15)}`
};

const UiInputNumber = {
    name: 'ui-input-number',
    props: { modelValue: Number, min: Number, max: Number, step: { type: Number, default: 1 }, disabled: Boolean },
    methods: {
        clamp(v) { if (this.min != null && v < this.min) v = this.min; if (this.max != null && v > this.max) v = this.max; return v; },
        onInput(e) { const v = e.target.value === '' ? null : Number(e.target.value); this.$emit('update:modelValue', v); },
        change(dir) { const v = this.clamp((this.modelValue || 0) + dir * this.step); this.$emit('update:modelValue', v); }
    },
    template: `<div class="sv-number" :class="disabled?'sv-number-disabled':''"><button @click="change(-1)" :disabled="disabled">−</button><input :value="modelValue" type="number" @input="onInput" :disabled="disabled"/><button @click="change(1)" :disabled="disabled">+</button></div>`,
    style: `.sv-number{display:inline-flex;align-items:center;border:1px solid var(--ui-border);border-radius:6px;overflow:hidden}
.sv-number button{width:28px;height:28px;border:none;background:var(--ui-bg);cursor:pointer}
.sv-number button:hover{background:var(--ui-border)}.sv-number input{width:60px;padding:4px 8px;border:none;outline:none;text-align:center}
.sv-number-disabled{opacity:.55}`
};

const UiSelect = {
    name: 'ui-select',
    props: { modelValue: [String, Number], options: { type: Array, default: () => [] }, placeholder: { type: String, default: '请选择' }, disabled: Boolean },
    data() { return { open: false }; },
    computed: {
        displayValue() {
            const o = this.options.find(x => (x.value ?? x) === this.modelValue);
            return o ? (o.label ?? o.text ?? o) : (this.modelValue ?? '');
        }
    },
    methods: {
        toggle() { if (!this.disabled) this.open = !this.open; },
        pick(opt) { const v = opt.value ?? opt; this.$emit('update:modelValue', v); this.$emit('change', v); this.open = false; }
    },
    template: `<div class="sv-select" :class="[open?'sv-select-open':'',disabled?'sv-select-disabled':'']" @click="toggle"><span v-if="displayValue" class="sv-select-val">{{displayValue}}</span><span v-else class="sv-select-ph">{{placeholder}}</span><span class="sv-select-arrow">▾</span><div v-if="open" class="sv-select-panel" @click.stop><div v-for="(opt,i) in options" :key="i" class="sv-select-opt" :class="{active: (opt.value??opt)===modelValue}" @click="pick(opt)">{{opt.label || opt.text || opt}}</div></div></div>`,
    style: `.sv-select{position:relative;display:inline-block;min-width:140px;padding:6px 28px 6px 12px;border:1px solid var(--ui-border);border-radius:6px;background:var(--ui-surface);cursor:pointer;user-select:none}
.sv-select-ph{color:var(--ui-muted)}.sv-select-arrow{position:absolute;right:10px;top:50%;transform:translateY(-50%);font-size:10px}
.sv-select-panel{position:absolute;left:0;top:100%;margin-top:4px;z-index:100;background:var(--ui-surface);border:1px solid var(--ui-border);border-radius:6px;box-shadow:0 8px 24px rgba(0,0,0,.1);min-width:100%;max-height:220px;overflow-y:auto}
.sv-select-opt{padding:6px 12px;cursor:pointer;font-size:13px}
.sv-select-opt:hover,.sv-select-opt.active{background:rgba(var(--ui-highlight-rgb),.1);color:var(--ui-ink)}
.sv-select-disabled{opacity:.5;cursor:not-allowed}`
};

const UiCheckbox = {
    name: 'ui-checkbox',
    props: { modelValue: [Boolean, Array], value: null, label: String, disabled: Boolean },
    computed: { checked() { return Array.isArray(this.modelValue) ? this.modelValue.indexOf(this.value) > -1 : !!this.modelValue; } },
    methods: {
        onChange(e) {
            let v;
            if (Array.isArray(this.modelValue)) {
                const arr = this.modelValue.slice();
                if (e.target.checked) arr.push(this.value);
                else { const i = arr.indexOf(this.value); if (i >= 0) arr.splice(i, 1); }
                v = arr;
            } else v = e.target.checked;
            this.$emit('update:modelValue', v);
        }
    },
    template: `<label class="sv-checkbox" :class="disabled?'disabled':''"><input type="checkbox" :checked="checked" :disabled="disabled" @change="onChange"/><span>{{label || value}}</span></label>`,
    style: `.sv-checkbox{display:inline-flex;align-items:center;gap:6px;cursor:pointer;font-size:14px}
.sv-checkbox.disabled{opacity:.5;cursor:not-allowed}`
};

const UiRadio = {
    name: 'ui-radio',
    props: { modelValue: [String, Number], value: null, label: String, disabled: Boolean },
    methods: { onChange() { this.$emit('update:modelValue', this.value); } },
    template: `<label class="sv-radio" :class="disabled?'disabled':''"><input type="radio" :value="value" :checked="modelValue===value" :disabled="disabled" @change="onChange"/><span>{{label || value}}</span></label>`,
    style: `.sv-radio{display:inline-flex;align-items:center;gap:6px;cursor:pointer;font-size:14px}.sv-radio.disabled{opacity:.5;cursor:not-allowed}`
};

const UiSwitch = {
    name: 'ui-switch',
    props: { modelValue: Boolean, disabled: Boolean },
    methods: { toggle() { if (!this.disabled) this.$emit('update:modelValue', !this.modelValue); } },
    template: `<span class="sv-switch" :class="[modelValue?'sv-switch-on':'',disabled?'disabled':'']" @click="toggle"><span class="sv-switch-inner"></span></span>`,
    style: `.sv-switch{display:inline-flex;align-items:center;cursor:pointer;user-select:none}
.sv-switch-inner{position:relative;width:40px;height:20px;background:var(--ui-border);border-radius:10px;transition:.2s;display:inline-block}
.sv-switch-inner::after{content:'';position:absolute;top:2px;left:2px;width:16px;height:16px;background:var(--ui-surface);border-radius:50%;transition:.2s}
.sv-switch-on .sv-switch-inner{background:var(--ui-highlight)}
.sv-switch-on .sv-switch-inner::after{left:22px}.sv-switch.disabled{opacity:.5;cursor:not-allowed}`
};

const UiSlider = {
    name: 'ui-slider',
    props: { modelValue: { type: Number, default: 0 }, min: { type: Number, default: 0 }, max: { type: Number, default: 100 }, step: { type: Number, default: 1 }, showValue: Boolean, disabled: Boolean },
    computed: { pct() { return ((this.modelValue - this.min) / (this.max - this.min)) * 100; } },
    methods: {
        onClick(e) { if (this.disabled) return; const r = e.currentTarget.getBoundingClientRect(); this._set((e.clientX - r.left) / r.width); },
        onDown(e) {
            if (this.disabled) return;
            const track = e.currentTarget.parentNode;
            const move = ev => { const r = track.getBoundingClientRect(); this._set((ev.clientX - r.left) / r.width); };
            const up = () => { document.removeEventListener('mousemove', move); document.removeEventListener('mouseup', up); };
            document.addEventListener('mousemove', move); document.addEventListener('mouseup', up);
        },
        _set(ratio) {
            let v = this.min + Math.round((this.max - this.min) * Math.max(0, Math.min(1, ratio)) / this.step) * this.step;
            v = Math.max(this.min, Math.min(this.max, v));
            this.$emit('update:modelValue', v);
        }
    },
    template: `<div class="sv-slider" :class="disabled?'disabled':''"><div class="sv-slider-track" @click="onClick"><div class="sv-slider-fill" :style="{width:pct+'%'}"></div><div class="sv-slider-thumb" :style="{left:pct+'%'}" @mousedown="onDown"></div></div><span v-if="showValue" class="sv-slider-val">{{modelValue}}</span></div>`,
    style: `.sv-slider{display:flex;align-items:center;gap:12px}
.sv-slider-track{position:relative;flex:1;height:6px;background:var(--ui-border);border-radius:3px;cursor:pointer}
.sv-slider-fill{position:absolute;left:0;top:0;height:100%;background:var(--ui-highlight);border-radius:3px}
.sv-slider-thumb{position:absolute;top:50%;transform:translate(-50%,-50%);width:16px;height:16px;background:var(--ui-surface);border:2px solid var(--ui-highlight);border-radius:50%}
.sv-slider-val{font-size:13px;color:var(--ui-ink);min-width:32px}.sv-slider.disabled{opacity:.5;cursor:not-allowed}`
};

const UiUpload = {
    name: 'ui-upload',
    props: { action: String, accept: String, multiple: Boolean, maxSize: Number },
    data() { return { files: [] }; },
    methods: {
        onPick(e) {
            const { valid, errors } = validateFiles(e.target.files, {
                accept: this.accept,
                maxSize: this.maxSize,
                multiple: this.multiple
            });
            errors.forEach(err => this.$emit('error', err));
            valid.forEach(f => {
                this.files.push(f);
                this.$emit('change', f);
                if (this.action) this._upload(f);
            });
            e.target.value = '';
        },
        async _upload(file) {
            if (!this.action) return;
            const fd = new FormData(); fd.append('file', file);
            try { const res = await fetch(this.action, { method: 'POST', body: fd }); this.$emit('success', await res.json()); }
            catch (e) { this.$emit('error', e); }
        },
        remove(i) { this.files.splice(i, 1); this.$emit('remove', i); }
    },
    template: `<div class="sv-upload"><label class="sv-upload-btn"><input type="file" style="display:none" :accept="accept" :multiple="multiple" @change="onPick"/><slot>点击上传</slot></label><ul v-if="files.length" class="sv-upload-list"><li v-for="(f,i) in files" :key="i">{{f.name}} <a @click.prevent="remove(i)">删除</a></li></ul></div>`,
    style: `.sv-upload-btn{display:inline-block;padding:6px 16px;border:1px dashed var(--ui-highlight);border-radius:6px;color:var(--ui-ink);cursor:pointer}
.sv-upload-list{list-style:none;padding:0;margin-top:8px}.sv-upload-list li{padding:4px 0;font-size:13px}`
};

const UiForm = {
    name: 'ui-form',
    props: { model: Object, rules: Object, labelWidth: { type: String, default: '100px' } },
    template: `<form class="sv-form" @submit.prevent><slot></slot></form>`,
    style: `.sv-form{display:flex;flex-direction:column;gap:14px}`
};

const UiFormItem = {
    name: 'ui-form-item',
    props: { label: String, prop: String, required: Boolean, error: String },
    template: `<div class="sv-form-item"><label v-if="label" class="sv-form-label" :class="{req: required}">{{label}}</label><div class="sv-form-content"><slot></slot><div v-if="error" class="sv-form-error">{{error}}</div></div></div>`,
    style: `.sv-form-item{display:flex;align-items:flex-start;gap:12px}
.sv-form-label{min-width:80px;color:var(--ui-muted);font-size:13px;padding-top:6px;flex-shrink:0}
.sv-form-label.req::before{content:'*';color:var(--ui-danger);margin-right:2px}
.sv-form-content{flex:1}
.sv-form-error{color:var(--ui-danger);font-size:12px;margin-top:4px}`
};
__e.UiInput = UiInput;
__e.UiTextarea = UiTextarea;
__e.UiInputNumber = UiInputNumber;
__e.UiSelect = UiSelect;
__e.UiCheckbox = UiCheckbox;
__e.UiRadio = UiRadio;
__e.UiSwitch = UiSwitch;
__e.UiSlider = UiSlider;
__e.UiUpload = UiUpload;
__e.UiForm = UiForm;
__e.UiFormItem = UiFormItem;
return __e;
})());

__registry.set("face/ui/data.js", (() => {
'use strict';
const __e = {};
const UiTable = {
    name: 'ui-table',
    props: { columns: { type: Array, default: () => [] }, data: { type: Array, default: () => [] }, stripe: Boolean, border: Boolean, emptyText: { type: String, default: '暂无数据' } },
    template: `<div class="sv-table-wrap" :class="{'sv-table-stripe':stripe,'sv-table-border':border}"><table class="sv-table"><thead><tr><th v-for="(c,i) in columns" :key="i" :style="{width:c.width||'auto'}">{{c.title || c.label}}</th></tr></thead><tbody><tr v-for="(row,ri) in data" :key="ri"><td v-for="(c,ci) in columns" :key="ci">{{row[c.prop] != null ? row[c.prop] : ''}}</td></tr><tr v-if="!data.length"><td :colspan="columns.length" class="sv-table-empty">{{emptyText}}</td></tr></tbody></table></div>`,
    style: `.sv-table-wrap{overflow-x:auto;border-radius:8px}
.sv-table{width:100%;border-collapse:collapse;font-size:13px;background:var(--ui-surface)}
.sv-table th{background:var(--ui-bg);color:var(--ui-ink);padding:10px 12px;text-align:left;font-weight:600}
.sv-table td{padding:8px 12px;border-bottom:1px solid var(--ui-bg)}
.sv-table-stripe tbody tr:nth-child(even) td{background:var(--ui-bg)}
.sv-table-border th,.sv-table-border td{border:1px solid var(--ui-border)}
.sv-table-empty{text-align:center;color:var(--ui-muted);padding:40px 20px}`
};

const UiPagination = {
    name: 'ui-pagination',
    props: { total: { type: Number, default: 0 }, pageSize: { type: Number, default: 10 }, currentPage: { type: Number, default: 1 }, pagerCount: { type: Number, default: 7 } },
    computed: {
        totalPages() { return Math.max(1, Math.ceil(this.total / this.pageSize)); },
        pages() {
            const t = this.totalPages, c = this.currentPage, half = Math.floor((this.pagerCount - 2) / 2);
            const list = [];
            if (t <= this.pagerCount) { for (let i = 1; i <= t; i++) list.push(i); return list; }
            list.push(1);
            let s = Math.max(2, c - half), e = Math.min(t - 1, c + half);
            if (s > 2) list.push('...');
            for (let i = s; i <= e; i++) list.push(i);
            if (e < t - 1) list.push('...');
            list.push(t);
            return list;
        }
    },
    methods: { goto(p) { if (p < 1 || p > this.totalPages || p === this.currentPage) return; this.$emit('update:currentPage', p); this.$emit('current-change', p); } },
    template: `<div class="sv-pager"><button @click="goto(currentPage-1)" :disabled="currentPage===1">上一页</button><span v-for="(p,i) in pages" :key="i" class="sv-pager-num" :class="{active:p===currentPage,dots:p==='...'}" @click="p!=='...'&&goto(p)">{{p}}</span><button @click="goto(currentPage+1)" :disabled="currentPage===totalPages">下一页</button><span class="sv-pager-total">共 {{total}} 条</span></div>`,
    style: `.sv-pager{display:flex;align-items:center;gap:4px;padding:8px 0;font-size:13px}
.sv-pager button{padding:4px 10px;border:1px solid var(--ui-border);background:var(--ui-surface);border-radius:4px;cursor:pointer}
.sv-pager button:hover:not(:disabled){border-color:var(--ui-highlight);color:var(--ui-ink)}
.sv-pager button:disabled{opacity:.5;cursor:not-allowed}
.sv-pager-num{min-width:28px;height:28px;line-height:28px;text-align:center;border-radius:4px;cursor:pointer}
.sv-pager-num:hover:not(.dots){background:rgba(var(--ui-highlight-rgb),.1);color:var(--ui-ink)}
.sv-pager-num.active{background:var(--ui-highlight);color:var(--ui-surface)}.sv-pager-num.dots{cursor:default}
.sv-pager-total{margin-left:12px;color:var(--ui-muted)}`
};

const UiTree = {
    name: 'ui-tree',
    props: { data: { type: Array, default: () => [] }, defaultExpandAll: Boolean, checkable: Boolean, selectedKeys: { type: Array, default: () => [] }, labelKey: { type: String, default: 'label' }, idKey: { type: String, default: 'id' } },
    data() { return { expanded: {}, touched: false, isSubtree: false }; },
    mounted() { this.isSubtree = !!(this.$el && this.$el.getAttribute && this.$el.getAttribute('data-subtree') === '1'); },
    computed: {
        effectiveExpanded() {
            if (this.touched || this.isSubtree) return this.expanded;
            const ex = {};
            this.data.forEach(n => { if (n.children && n.children.length) ex[n[this.idKey]] = true; });
            return ex;
        }
    },
    methods: {
        toggle(n) {
            this.touched = true;
            this.expanded = Object.assign({}, this.effectiveExpanded);
            this.$set(this.expanded, n[this.idKey], !this.expanded[n[this.idKey]]);
        },
        onClick(n) { this.$emit('select', n); },
        iconOf(n) {
            if (n.icon) return n.icon;
            return n.children && n.children.length ? (this.effectiveExpanded[n[this.idKey]] ? 'folder-open' : 'folder') : 'file';
        }
    },
    template: `<div class="sv-tree"><template v-for="(node,i) in data" :key="i"><div class="sv-tree-node" :class="{'sv-tree-active': selectedKeys.indexOf(node[idKey])>-1,'sv-tree-branch': node.children && node.children.length,'sv-tree-open': effectiveExpanded[node[idKey]]}" @click="onClick(node)"><span class="sv-tree-arrow" :class="{open: effectiveExpanded[node[idKey]],leaf: !(node.children && node.children.length)}" @click.stop="toggle(node)"></span><ui-icon class="sv-tree-icon" :name="iconOf(node)" :size="15" :tone="node.tone || ''"></ui-icon><span class="sv-tree-label">{{node[labelKey] || node.name}}</span></div><div v-show="node.children && node.children.length && effectiveExpanded[node[idKey]]" class="sv-tree-children"><ui-tree data-subtree="1" :data="node.children" :selected-keys="selectedKeys" :label-key="labelKey" :id-key="idKey" @select="$emit('select', $event)"/></div></template></div>`,
    style: `.sv-tree-node{padding:4px 8px;cursor:pointer;border-radius:4px;display:flex;align-items:center;gap:5px;font-size:13px}
.sv-tree-node:hover{background:rgba(var(--ui-highlight-rgb),.06)}
.sv-tree-active{background:rgba(var(--ui-highlight-rgb),.12);color:var(--ui-ink)}
.sv-tree-arrow{width:16px;height:16px;flex:0 0 16px;display:inline-flex;align-items:center;justify-content:center;color:var(--ui-muted);border-radius:3px}
.sv-tree-arrow:hover{background:rgba(var(--ui-highlight-rgb),.12);color:var(--ui-highlight)}
.sv-tree-arrow::before{content:'';width:0;height:0;border-left:7px solid currentColor;border-top:5px solid transparent;border-bottom:5px solid transparent;transition:transform .15s ease}
.sv-tree-arrow.open::before{transform:rotate(90deg)}
.sv-tree-arrow.leaf{cursor:default;visibility:hidden}
.sv-tree-arrow.leaf:hover{background:none}
.sv-tree-icon{color:var(--ui-muted)}
.sv-tree-branch>.sv-tree-icon{color:var(--ui-warn,#d99b45)}
.sv-tree-open>.sv-tree-icon{color:var(--ui-highlight)}
.sv-tree-label{overflow:hidden;text-overflow:ellipsis}
.sv-tree-children{padding-left:14px;margin-left:8px;border-left:1px dashed var(--ui-border,#d5e2f0)}`
};

const UiList = {
    name: 'ui-list',
    props: { data: { type: Array, default: () => [] }, bordered: Boolean },
    template: `<div class="sv-list" :class="{bordered}"><div v-for="(item,i) in data" :key="i" class="sv-list-item"><slot :item="item" :index="i">{{item}}</slot></div><div v-if="!data.length" class="sv-list-empty">暂无数据</div></div>`,
    style: `.sv-list{background:var(--ui-surface);border-radius:8px}.sv-list.bordered{border:1px solid var(--ui-border)}
.sv-list-item{padding:10px 14px;border-bottom:1px solid var(--ui-bg)}.sv-list-item:last-child{border-bottom:none}
.sv-list-empty{padding:30px;text-align:center;color:var(--ui-muted)}`
};

const UiTabs = {
    name: 'ui-tabs',
    props: { modelValue: [String, Number], tabs: { type: Array, default: () => [] } },
    methods: { switchTo(name) { this.$emit('update:modelValue', name); this.$emit('tab-click', name); } },
    template: `<div class="sv-tabs"><div class="sv-tabs-bar"><div v-for="(t,i) in tabs" :key="i" class="sv-tabs-tab" :class="{active: t.name===modelValue}" @click="switchTo(t.name)">{{t.label || t.title || t.name}}</div></div><div class="sv-tabs-body"><slot :active="modelValue"></slot></div></div>`,
    style: `.sv-tabs-bar{display:flex;gap:4px;border-bottom:1px solid var(--ui-border)}
.sv-tabs-tab{padding:10px 18px;cursor:pointer;font-size:14px;color:var(--ui-muted);border-bottom:2px solid transparent;margin-bottom:-1px}
.sv-tabs-tab:hover{color:var(--ui-ink)}.sv-tabs-tab.active{color:var(--ui-ink);border-bottom-color:var(--ui-highlight);font-weight:600}
.sv-tabs-body{padding:12px 0}`
};

const UiCollapse = {
    name: 'ui-collapse',
    props: { modelValue: { type: Array, default: () => [] }, items: { type: Array, default: () => [] } },
    methods: { toggle(name) { const arr = this.modelValue.includes(name) ? this.modelValue.filter(x => x !== name) : [...this.modelValue, name]; this.$emit('update:modelValue', arr); } },
    template: `<div class="sv-collapse"><div v-for="(it,i) in items" :key="i" class="sv-collapse-item"><div class="sv-collapse-head" @click="toggle(it.name)">{{it.title}} <ui-icon :name="modelValue.includes(it.name) ? 'arrow-down' : 'arrow-right'" :size="12"></ui-icon></div><div v-if="modelValue.includes(it.name)" class="sv-collapse-body">{{it.content}}<slot :name="it.name"></slot></div></div></div>`,
    style: `.sv-collapse{border:1px solid var(--ui-border);border-radius:8px;overflow:hidden}
.sv-collapse-item{border-bottom:1px solid var(--ui-border)}.sv-collapse-item:last-child{border-bottom:none}
.sv-collapse-head{padding:10px 14px;cursor:pointer;display:flex;justify-content:space-between;background:var(--ui-bg);font-weight:500}
.sv-collapse-head:hover{background:var(--ui-bg)}.sv-collapse-body{padding:12px 14px;font-size:13px;color:var(--ui-muted)}`
};

const UiTimeline = {
    name: 'ui-timeline',
    props: { items: { type: Array, default: () => [] } },
    template: `<ul class="sv-timeline"><li v-for="(it,i) in items" :key="i" class="sv-timeline-item"><span class="sv-timeline-dot" :style="{background: it.color||'var(--ui-highlight)'}"></span><div class="sv-timeline-content"><div class="sv-timeline-time" v-if="it.time">{{it.time}}</div><div class="sv-timeline-title">{{it.title || it.content}}</div><div class="sv-timeline-desc" v-if="it.desc">{{it.desc}}</div></div></li></ul>`,
    style: `.sv-timeline{list-style:none;padding:0;position:relative}
.sv-timeline-item{padding-left:24px;padding-bottom:16px;position:relative}
.sv-timeline-item::before{content:'';position:absolute;left:6px;top:16px;bottom:0;width:1px;background:var(--ui-border)}
.sv-timeline-item:last-child::before{display:none}
.sv-timeline-dot{position:absolute;left:0;top:4px;width:12px;height:12px;border-radius:50%}
.sv-timeline-time{font-size:12px;color:var(--ui-muted)}.sv-timeline-title{font-weight:500;font-size:13px}
.sv-timeline-desc{font-size:12px;color:var(--ui-muted)}`
};

const UiCard = {
    name: 'ui-card',
    props: { title: String, shadow: { type: String, default: 'always' } },
    template: `<div class="sv-card" :class="'sv-card-'+shadow"><div class="sv-card-head" v-if="title"><slot name="header">{{title}}</slot></div><div class="sv-card-body"><slot></slot></div></div>`,
    style: `.sv-card{background:var(--ui-surface);border-radius:10px;border:1px solid var(--ui-border)}
.sv-card-always{box-shadow:0 2px 12px rgba(0,0,0,.06)}
.sv-card-head{padding:12px 16px;border-bottom:1px solid var(--ui-bg);font-weight:600;color:var(--ui-ink)}
.sv-card-body{padding:16px}`
};

const UiDescriptions = {
    name: 'ui-descriptions',
    props: { items: { type: Array, default: () => [] }, column: { type: Number, default: 2 }, border: Boolean },
    computed: {
        rows() { const r = []; for (let i = 0; i < this.items.length; i += this.column) r.push(this.items.slice(i, i + this.column)); return r; }
    },
    template: `<table class="sv-desc" :class="{bordered: border}"><tbody><tr v-for="(row,i) in rows" :key="i"><template v-for="(it,j) in row" :key="j"><td class="sv-desc-label">{{it.label}}</td><td class="sv-desc-val">{{it.value}}</td></template></tr></tbody></table>`,
    style: `.sv-desc{width:100%;font-size:13px;border-collapse:collapse;background:var(--ui-surface)}
.sv-desc-label{padding:8px 14px;color:var(--ui-muted);background:var(--ui-bg);font-weight:500}
.sv-desc-val{padding:8px 14px}.sv-desc.bordered td{border:1px solid var(--ui-border)}`
};

const UiStatistic = {
    name: 'ui-statistic',
    props: { title: String, value: [Number, String], prefix: String, suffix: String, precision: Number },
    computed: {
        formatValue() {
            if (typeof this.value === 'number' && this.precision != null) return this.value.toFixed(this.precision);
            return this.value;
        }
    },
    template: `<div class="sv-stat"><div class="sv-stat-title">{{title}}</div><div class="sv-stat-value"><span class="sv-stat-prefix">{{prefix}}</span>{{formatValue}}<span class="sv-stat-suffix">{{suffix}}</span></div></div>`,
    style: `.sv-stat{text-align:center;padding:12px}
.sv-stat-title{font-size:12px;color:var(--ui-muted);margin-bottom:6px}
.sv-stat-value{font-size:24px;font-weight:700;color:var(--ui-ink)}
.sv-stat-prefix,.sv-stat-suffix{font-size:14px;color:var(--ui-muted);margin:0 4px}`
};

const UiAvatar = {
    name: 'ui-avatar',
    props: { src: String, size: { type: Number, default: 40 }, shape: { type: String, default: 'circle' } },
    template: `<div class="sv-avatar" :style="{width:size+'px',height:size+'px',borderRadius:shape==='circle'?'50%':shape==='square'?'6px':shape}"><img v-if="src" :src="src" style="width:100%;height:100%;object-fit:cover"/><slot v-else></slot></div>`,
    style: `.sv-avatar{display:inline-flex;align-items:center;justify-content:center;background:var(--ui-border);color:var(--ui-muted);overflow:hidden;font-size:14px}`
};

const UiProgress = {
    name: 'ui-progress',
    props: { percentage: { type: Number, default: 0 }, status: String, showText: { type: Boolean, default: true } },
    computed: {
        statusClass() {
            if (this.status) return 'sv-prog-' + this.status;
            if (this.percentage >= 100) return 'sv-prog-success';
            if (this.percentage >= 80) return 'sv-prog-warning';
            return 'sv-prog-default';
        }
    },
    template: `<div class="sv-prog"><div class="sv-prog-bar"><div class="sv-prog-inner" :class="statusClass" :style="{width:percentage+'%'}"></div></div><span class="sv-prog-text" v-if="showText">{{percentage}}%</span></div>`,
    style: `.sv-prog{display:flex;align-items:center;gap:10px}
.sv-prog-bar{flex:1;height:8px;background:var(--ui-border);border-radius:4px;overflow:hidden}
.sv-prog-inner{height:100%;border-radius:4px;transition:width .3s}
.sv-prog-default{background:var(--ui-highlight)}.sv-prog-success{background:var(--ui-success)}.sv-prog-warning{background:var(--ui-warn)}.sv-prog-danger{background:var(--ui-danger)}
.sv-prog-text{font-size:12px;color:var(--ui-muted);min-width:36px;text-align:right}`
};
__e.UiTable = UiTable;
__e.UiPagination = UiPagination;
__e.UiTree = UiTree;
__e.UiList = UiList;
__e.UiTabs = UiTabs;
__e.UiCollapse = UiCollapse;
__e.UiTimeline = UiTimeline;
__e.UiCard = UiCard;
__e.UiDescriptions = UiDescriptions;
__e.UiStatistic = UiStatistic;
__e.UiAvatar = UiAvatar;
__e.UiProgress = UiProgress;
return __e;
})());

__registry.set("face/ui/feedback.js", (() => {
'use strict';
const __e = {};
const { Message, Notification } = __mod("face/shared/message.js");
const { resolveIcon } = __mod("face/core/icons.js");

const UiModal = {
    name: 'ui-modal',
    props: { modelValue: Boolean, title: String, width: { type: String, default: '500px' }, closeOnClickModal: { type: Boolean, default: true } },
    methods: { close() { this.$emit('update:modelValue', false); this.$emit('close'); }, onMask() { if (this.closeOnClickModal) this.close(); } },
    template: `<div v-if="modelValue" class="sv-modal-mask" @click.self="onMask"><div class="sv-modal" :style="{width}"><div class="sv-modal-head">{{title}}<span class="sv-modal-close" @click="close"><ui-icon name="close" :size="16"></ui-icon></span></div><div class="sv-modal-body"><slot></slot></div><div class="sv-modal-foot"><slot name="footer"><button class="sv-btn" @click="close">取消</button><button class="sv-btn sv-btn-primary" @click="$emit('confirm')">确定</button></slot></div></div></div>`,
    style: `.sv-modal-mask{position:fixed;inset:0;background:rgba(0,0,0,.5);backdrop-filter:blur(4px);display:flex;align-items:center;justify-content:center;z-index:10000}
.sv-modal{background:var(--ui-surface);border-radius:12px;max-height:85vh;display:flex;flex-direction:column;box-shadow:0 20px 60px rgba(0,0,0,.3)}
.sv-modal-head{padding:16px 20px;border-bottom:1px solid var(--ui-border);font-weight:600;display:flex;justify-content:space-between;align-items:center}
.sv-modal-close{cursor:pointer;font-size:20px;color:var(--ui-muted);line-height:1}.sv-modal-close:hover{color:var(--ui-danger)}
.sv-modal-body{padding:20px;overflow-y:auto;flex:1}
.sv-modal-foot{padding:12px 20px;border-top:1px solid var(--ui-border);display:flex;justify-content:flex-end;gap:8px}`
};

const UiDrawer = {
    name: 'ui-drawer',
    props: { modelValue: Boolean, title: String, direction: { type: String, default: 'right' }, size: { type: String, default: '400px' } },
    computed: { style() { const s = {}; if (this.direction === 'left' || this.direction === 'right') s.width = this.size; else s.height = this.size; return s; } },
    methods: { close() { this.$emit('update:modelValue', false); } },
    template: `<div v-if="modelValue" class="sv-drawer-mask" @click.self="close"><div class="sv-drawer" :class="'sv-drawer-'+direction" :style="style"><div class="sv-drawer-head">{{title}}<span class="sv-drawer-close" @click="close"><ui-icon name="close" :size="16"></ui-icon></span></div><div class="sv-drawer-body"><slot></slot></div></div></div>`,
    style: `.sv-drawer-mask{position:fixed;inset:0;background:rgba(0,0,0,.5);z-index:10000}
.sv-drawer{position:absolute;background:var(--ui-surface);display:flex;flex-direction:column;box-shadow:0 10px 40px rgba(0,0,0,.2)}
.sv-drawer-right{right:0;top:0;bottom:0}.sv-drawer-left{left:0;top:0;bottom:0}
.sv-drawer-top{top:0;left:0;right:0}.sv-drawer-bottom{bottom:0;left:0;right:0}
.sv-drawer-head{padding:16px 20px;border-bottom:1px solid var(--ui-border);font-weight:600;display:flex;justify-content:space-between}
.sv-drawer-close{cursor:pointer;font-size:20px;color:var(--ui-muted)}
.sv-drawer-body{padding:20px;overflow-y:auto;flex:1}`
};

const UiTooltip = {
    name: 'ui-tooltip',
    props: { content: String, placement: { type: String, default: 'top' } },
    data() { return { show: false }; },
    template: `<span class="sv-tip" @mouseenter="show=true" @mouseleave="show=false"><slot></slot><span v-if="show" class="sv-tip-popup" :class="'sv-tip-'+placement">{{content}}</span></span>`,
    style: `.sv-tip{position:relative;display:inline-block}
.sv-tip-popup{position:absolute;background:rgba(30,41,59,.95);color:var(--ui-surface);padding:6px 10px;border-radius:6px;font-size:12px;white-space:nowrap;z-index:10000;pointer-events:none}
.sv-tip-top{bottom:100%;left:50%;transform:translate(-50%,-6px)}
.sv-tip-bottom{top:100%;left:50%;transform:translate(-50%,6px)}
.sv-tip-left{right:100%;top:50%;transform:translate(-6px,-50%)}
.sv-tip-right{left:100%;top:50%;transform:translate(6px,-50%)}`
};

const UiPopover = {
    name: 'ui-popover',
    props: { content: String, trigger: { type: String, default: 'click' }, placement: { type: String, default: 'bottom' } },
    data() { return { show: false }; },
    template: `<span class="sv-popover-wrap" @click="trigger==='click'&&(show=!show)" @mouseenter="trigger==='hover'&&(show=true)" @mouseleave="trigger==='hover'&&(show=false)"><slot></slot><div v-if="show" class="sv-popover" :class="'sv-popover-'+placement"><slot name="content">{{content}}</slot></div></span>`,
    style: `.sv-popover-wrap{position:relative;display:inline-block}
.sv-popover{position:absolute;background:var(--ui-surface);border:1px solid var(--ui-border);border-radius:8px;padding:10px 12px;font-size:13px;box-shadow:0 8px 24px rgba(0,0,0,.1);z-index:10000;min-width:120px}
.sv-popover-bottom{top:100%;left:50%;transform:translate(-50%,6px)}
.sv-popover-top{bottom:100%;left:50%;transform:translate(-50%,-6px)}
.sv-popover-left{right:100%;top:50%;transform:translate(-6px,-50%)}
.sv-popover-right{left:100%;top:50%;transform:translate(6px,-50%)}`
};

const UiAlert = {
    name: 'ui-alert',
    props: { title: String, type: { type: String, default: 'info' }, closable: Boolean, showIcon: Boolean, description: String },
    data() { return { closed: false }; },
    computed: { icon() { return { info: 'bulb', success: 'check-circle', warning: 'alert', error: 'x-circle' }[this.type] || 'bulb'; } },
    template: `<div v-if="!closed" class="sv-alert" :class="'sv-alert-'+type"><ui-icon v-if="showIcon" :name="icon" :size="18"></ui-icon><div class="sv-alert-body"><div v-if="title" class="sv-alert-title">{{title}}</div><div v-if="description" class="sv-alert-desc">{{description}}</div><slot></slot></div><span v-if="closable" class="sv-alert-close" @click="closed=true; $emit('close')"><ui-icon name="close" :size="14"></ui-icon></span></div>`,
    style: `.sv-alert{display:flex;gap:10px;padding:10px 14px;border-radius:8px;font-size:13px;align-items:flex-start}
.sv-alert-info{background:var(--ui-bg);color:var(--ui-ink);border-left:3px solid var(--ui-highlight)}
.sv-alert-success{background:var(--ui-success-soft);color:var(--ui-success);border-left:3px solid var(--ui-success)}
.sv-alert-warning{background:var(--ui-warn-soft);color:var(--ui-warn);border-left:3px solid var(--ui-warn)}
.sv-alert-error{background:var(--ui-danger-soft);color:var(--ui-danger);border-left:3px solid var(--ui-danger)}
.sv-alert-title{font-weight:600;margin-bottom:2px}.sv-alert-desc{font-size:12px;opacity:.85}
.sv-alert-close{cursor:pointer;margin-left:auto;display:inline-flex;align-items:center}`
};

const UiSpin = {
    name: 'ui-spin',
    props: { size: { type: Number, default: 24 }, tip: String, spinning: { type: Boolean, default: true } },
    template: `<div class="sv-spin" v-show="spinning"><div class="sv-spin-ani" :style="{width:size+'px',height:size+'px'}"><ui-icon name="spinner" :size="size"></ui-icon></div><span class="sv-spin-tip" v-if="tip">{{tip}}</span></div>`,
    style: `.sv-spin{display:inline-flex;flex-direction:column;align-items:center;gap:6px}
.sv-spin-ani{display:inline-flex;color:var(--ui-ink);animation:sv-spin 1s linear infinite}
.sv-spin-tip{font-size:12px;color:var(--ui-ink)}@keyframes sv-spin{to{transform:rotate(360deg)}}`
};

const UiSkeleton = {
    name: 'ui-skeleton',
    props: { rows: { type: Number, default: 3 }, animated: { type: Boolean, default: true }, loading: { type: Boolean, default: true } },
    template: `<div v-if="loading" class="sv-skeleton" :class="{animated}"><div v-for="i in rows" :key="i" class="sv-skeleton-row"></div></div><slot v-else></slot>`,
    style: `.sv-skeleton{padding:12px 0}
.sv-skeleton-row{height:14px;background:var(--ui-border);border-radius:4px;margin-bottom:10px}
.sv-skeleton.animated .sv-skeleton-row{background:linear-gradient(90deg,var(--ui-border),var(--ui-bg),var(--ui-border));background-size:200% 100%;animation:sv-skel 1.4s ease-in-out infinite}
@keyframes sv-skel{0%{background-position:200% 0}100%{background-position:-200% 0}}`
};

const UiEmpty = {
    name: 'ui-empty',
    props: { description: { type: String, default: '暂无数据' } },
    template: `<div class="sv-empty"><div class="sv-empty-icon"><ui-icon name="archive" :size="44" tone="muted"></ui-icon></div><div class="sv-empty-desc">{{description}}</div><slot></slot></div>`,
    style: `.sv-empty{padding:40px 20px;text-align:center;color:var(--ui-muted)}
.sv-empty-icon{margin-bottom:12px}.sv-empty-desc{font-size:14px}`
};

const UiResult = {
    name: 'ui-result',
    props: { status: { type: String, default: 'info' }, title: String, subTitle: String },
    computed: {
        icon() { return { success: 'check-circle', error: 'x-circle', warning: 'alert', info: 'help' }[this.status] || 'help'; },
        tone() { return { success: 'success', error: 'danger', warning: 'warn', info: 'brand' }[this.status] || 'brand'; }
    },
    template: `<div class="sv-result"><div class="sv-result-icon"><ui-icon :name="icon" :size="56" :tone="tone"></ui-icon></div><div class="sv-result-title">{{title}}</div><div class="sv-result-sub">{{subTitle}}</div><div class="sv-result-extra"><slot></slot></div></div>`,
    style: `.sv-result{text-align:center;padding:40px 20px}
.sv-result-icon{display:flex;justify-content:center}.sv-result-title{font-size:20px;font-weight:600;color:var(--ui-ink);margin-top:12px}
.sv-result-sub{color:var(--ui-muted);font-size:13px;margin-top:6px}.sv-result-extra{margin-top:20px}`
};
__e.Message = Message;
__e.Notification = Notification;
__e.UiModal = UiModal;
__e.UiDrawer = UiDrawer;
__e.UiTooltip = UiTooltip;
__e.UiPopover = UiPopover;
__e.UiAlert = UiAlert;
__e.UiSpin = UiSpin;
__e.UiSkeleton = UiSkeleton;
__e.UiEmpty = UiEmpty;
__e.UiResult = UiResult;
return __e;
})());

__registry.set("face/ui/nav.js", (() => {
'use strict';
const __e = {};
const UiMenu = {
    name: 'ui-menu',
    props: { modelValue: [String, Number], items: { type: Array, default: () => [] }, mode: { type: String, default: 'horizontal' } },
    methods: { pick(it) { this.$emit('update:modelValue', it.name); this.$emit('select', it); } },
    template: `<ul class="sv-menu" :class="'sv-menu-'+mode"><li v-for="(it,i) in items" :key="i" class="sv-menu-item" :class="{active: modelValue===it.name}" @click="pick(it)"><ui-icon v-if="it.icon" :name="it.icon" :size="15"></ui-icon> <span>{{it.label || it.name}}</span></li></ul>`,
    style: `.sv-menu{list-style:none;padding:0;margin:0;display:flex;gap:4px}
.sv-menu-vertical{flex-direction:column}
.sv-menu-item{padding:8px 16px;border-radius:8px;cursor:pointer;font-size:14px;color:var(--ui-muted);transition:.15s;display:flex;align-items:center;gap:8px}
.sv-menu-item:hover{background:rgba(var(--ui-highlight-rgb),.08);color:var(--ui-ink)}
.sv-menu-item.active{background:var(--ui-highlight);color:var(--ui-surface)}`
};

const UiBreadcrumb = {
    name: 'ui-breadcrumb',
    props: { items: { type: Array, default: () => [] }, separator: { type: String, default: '/' } },
    template: `<nav class="sv-breadcrumb"><template v-for="(it,i) in items" :key="i"><span class="sv-breadcrumb-item" :class="{'is-link': i<items.length-1}">{{it.label || it}}</span><span v-if="i<items.length-1" class="sv-breadcrumb-sep">{{separator}}</span></template></nav>`,
    style: `.sv-breadcrumb{font-size:13px;color:var(--ui-muted);display:flex;align-items:center;gap:6px}
.sv-breadcrumb-item.is-link{color:var(--ui-ink);cursor:pointer}.sv-breadcrumb-sep{color:var(--ui-border)}`
};

const UiDropdown = {
    name: 'ui-dropdown',
    props: { items: { type: Array, default: () => [] }, trigger: { type: String, default: 'click' } },
    data() { return { show: false }; },
    methods: { pick(it) { this.$emit('command', it); this.show = false; } },
    template: `<div class="sv-dd" @mouseleave="trigger==='hover'&&(show=false)"><span @click="trigger==='click'&&(show=!show)" @mouseenter="trigger==='hover'&&(show=true)"><slot></slot></span><div v-if="show" class="sv-dd-panel"><div v-for="(it,i) in items" :key="i" class="sv-dd-item" @click="pick(it)">{{it.label || it}}</div></div></div>`,
    style: `.sv-dd{position:relative;display:inline-block}
.sv-dd-panel{position:absolute;top:100%;left:0;margin-top:4px;background:var(--ui-surface);border:1px solid var(--ui-border);border-radius:8px;box-shadow:0 8px 24px rgba(0,0,0,.1);min-width:120px;z-index:10000;padding:4px 0}
.sv-dd-item{padding:6px 14px;cursor:pointer;font-size:13px}.sv-dd-item:hover{background:rgba(var(--ui-highlight-rgb),.1);color:var(--ui-ink)}`
};

const UiSteps = {
    name: 'ui-steps',
    props: { active: { type: Number, default: 0 }, items: { type: Array, default: () => [] } },
    template: `<div class="sv-steps"><div v-for="(it,i) in items" :key="i" class="sv-step" :class="{active: i===active, done: i<active}"><span class="sv-step-num">{{i+1}}</span><span class="sv-step-title">{{it.title || it}}</span><span v-if="i<items.length-1" class="sv-step-line"></span></div></div>`,
    style: `.sv-steps{display:flex;align-items:center;gap:0}
.sv-step{display:flex;align-items:center;gap:8px;color:var(--ui-muted);flex-shrink:0}
.sv-step.active{color:var(--ui-ink)}.sv-step.done{color:var(--ui-success)}
.sv-step-num{width:24px;height:24px;border-radius:50%;background:var(--ui-border);color:var(--ui-surface);display:flex;align-items:center;justify-content:center;font-size:12px}
.sv-step.active .sv-step-num{background:var(--ui-highlight)}.sv-step.done .sv-step-num{background:var(--ui-success)}
.sv-step-title{font-size:13px}.sv-step-line{flex:1;min-width:40px;height:1px;background:var(--ui-border);margin:0 12px}`
};

const UiAnchor = {
    name: 'ui-anchor',
    props: { items: { type: Array, default: () => [] } },
    methods: { go(id) { const el = document.getElementById(id); if (el) el.scrollIntoView({ behavior: 'smooth' }); } },
    template: `<nav class="sv-anchor"><a v-for="(it,i) in items" :key="i" class="sv-anchor-item" @click.prevent="go(it.id)">{{it.label || it.id}}</a></nav>`,
    style: `.sv-anchor{display:flex;flex-direction:column;gap:4px}
.sv-anchor-item{padding:4px 8px;font-size:13px;color:var(--ui-muted);text-decoration:none;border-radius:4px;cursor:pointer}
.sv-anchor-item:hover{background:rgba(var(--ui-highlight-rgb),.1);color:var(--ui-ink)}`
};
__e.UiMenu = UiMenu;
__e.UiBreadcrumb = UiBreadcrumb;
__e.UiDropdown = UiDropdown;
__e.UiSteps = UiSteps;
__e.UiAnchor = UiAnchor;
return __e;
})());

__registry.set("face/ui/other.js", (() => {
'use strict';
const __e = {};
const UiBacktop = {
    name: 'ui-backtop',
    props: { visibilityHeight: { type: Number, default: 200 }, right: { type: Number, default: 40 }, bottom: { type: Number, default: 40 } },
    data() { return { show: false }; },
    mounted() {
        const h = () => { this.show = window.scrollY > this.visibilityHeight; };
        window.addEventListener('scroll', h, { passive: true }); h(); this._h = h;
    },
    beforeDestroy() { window.removeEventListener('scroll', this._h); },
    methods: { scrollTop() { window.scrollTo({ top: 0, behavior: 'smooth' }); } },
    template: `<div v-if="show" class="sv-backtop" :style="{right:right+'px',bottom:bottom+'px'}" @click="scrollTop"><ui-icon name="arrow-up" :size="18"></ui-icon></div>`,
    style: `.sv-backtop{position:fixed;width:40px;height:40px;border-radius:50%;background:var(--ui-highlight);color:var(--ui-surface);display:flex;align-items:center;justify-content:center;cursor:pointer;box-shadow:0 4px 16px rgba(var(--ui-highlight-rgb),.4);transition:.2s;font-size:20px;z-index:1000}
.sv-backtop:hover{transform:translateY(-2px);background:var(--ui-highlight)}`
};

const UiWatermark = {
    name: 'ui-watermark',
    props: { content: { type: String, default: 'SimpleVue' }, opacity: { type: Number, default: 0.15 }, fontSize: { type: Number, default: 16 }, rotate: { type: Number, default: -20 }, gap: { type: Number, default: 100 } },
    computed: {
        maskStyle() {
            const svg = `<svg xmlns='http://www.w3.org/2000/svg' width='${this.gap}' height='${this.gap}'><text x='50%' y='50%' fill='rgba(0,0,0,${this.opacity})' font-size='${this.fontSize}' transform='rotate(${this.rotate} 50 50)' text-anchor='middle'>${this.content}</text></svg>`;
            const url = `url("data:image/svg+xml;base64,${btoa(unescape(encodeURIComponent(svg)))}")`;
            return { position: 'absolute', inset: 0, pointerEvents: 'none', backgroundImage: url, backgroundRepeat: 'repeat', zIndex: 1 };
        }
    },
    template: `<div style="position:relative;overflow:hidden"><div :style="maskStyle"></div><div style="position:relative;z-index:2"><slot></slot></div></div>`
};

const UiQRCode = {
    name: 'ui-qrcode',
    props: { value: String, size: { type: Number, default: 160 } },
    template: `<div :style="{width:size+'px',height:size+'px',background:'var(--ui-surface)',border:'1px solid var(--ui-border)',borderRadius:'var(--ui-radius-sm)',display:'flex',alignItems:'center',justifyContent:'center',fontSize:'12px',color:'var(--ui-muted)',textAlign:'center'}">QR: {{value}}</div>`
};
__e.UiBacktop = UiBacktop;
__e.UiWatermark = UiWatermark;
__e.UiQRCode = UiQRCode;
return __e;
})());

__registry.set("face/ui/code.js", (() => {
'use strict';
const __e = {};
let _cmLoading = null;
let _cmLoaded = false;
function loadCodeMirror() {
    if (typeof window !== 'undefined' && window.CodeMirror) return Promise.resolve(window.CodeMirror);
    if (_cmLoading) return _cmLoading;
    _cmLoading = new Promise((resolve, reject) => {
        const base = 'https://cdn.jsdelivr.net/npm/codemirror@5.65.16';
        const addCss = (href) => {
            const l = document.createElement('link');
            l.rel = 'stylesheet'; l.href = href;
            document.head.appendChild(l);
        };
        addCss(base + '/lib/codemirror.css');
        addCss(base + '/theme/material-darker.css');
        const s = document.createElement('script');
        s.src = base + '/lib/codemirror.min.js';
        s.onload = () => {
            const modes = ['sql', 'javascript', 'xml', 'css', 'python', 'java', 'clike', 'shell', 'yaml', 'markdown', 'properties'];
            let loaded = 0;
            modes.forEach(m => {
                const ms = document.createElement('script');
                ms.src = base + '/mode/' + m + '/' + m + '.min.js';
                ms.onload = ms.onerror = () => {
                    if (++loaded === modes.length) { _cmLoaded = true; resolve(window.CodeMirror); }
                };
                document.head.appendChild(ms);
            });
        };
        s.onerror = () => reject(new Error('CodeMirror 加载失败'));
        document.head.appendChild(s);
    });
    return _cmLoading;
}

let _markedLoading = null;
let _markedLoaded = false;
function loadMarked() {
    if (typeof window !== 'undefined' && window.marked) return Promise.resolve(window.marked);
    if (_markedLoading) return _markedLoading;
    _markedLoading = new Promise((resolve, reject) => {
        const s = document.createElement('script');
        s.src = 'https://cdn.jsdelivr.net/npm/marked@12.0.2/marked.min.js';
        s.onload = () => { _markedLoaded = true; resolve(window.marked); };
        s.onerror = () => reject(new Error('marked 加载失败'));
        document.head.appendChild(s);
    });
    return _markedLoading;
}

const LANG_MAP = {
    plaintext: 'text/plain', text: 'text/plain',
    javascript: 'text/javascript', js: 'text/javascript',
    sql: 'text/x-sql',
    java: 'text/x-java',
    python: 'text/x-python', py: 'text/x-python',
    xml: 'text/xml', html: 'text/html',
    css: 'text/css',
    shell: 'text/x-sh', bash: 'text/x-sh',
    yaml: 'text/x-yaml', yml: 'text/x-yaml',
    markdown: 'text/x-markdown', md: 'text/x-markdown',
    properties: 'text/x-properties',
    json: 'application/json',
    c: 'text/x-csrc', cpp: 'text/x-c++src'
};


const UiCodeEditor = {
    name: 'ui-code-editor',
    props: {
        modelValue: { type: String, default: '' },
        language: { type: String, default: 'plaintext' },
        height: { type: String, default: '320px' },
        readonly: { type: Boolean, default: false },
        showLineNumbers: { type: Boolean, default: true },
        theme: { type: String, default: 'dark' },
        showToolbar: { type: Boolean, default: true },
        highlight: { type: Boolean, default: false },   
        cmTheme: { type: String, default: 'material-darker' }
    },
    data() { return { lineCount: 1, useCM: false, error: '' }; },
    watch: {
        modelValue: {
            handler(nv) {
                if (this.useCM && this.cm) {
                    if (this.cm.getValue() !== (nv || '')) this.cm.setValue(nv || '');
                    return;
                }
                const ta = this.$el && this.$el.querySelector('.sv-code-textarea');
                if (ta && ta.value !== (nv || '')) {
                    ta.value = nv || '';
                    this._updateNums();
                }
            }
        },
        language() {
            if (this.useCM && this.cm) {
                const mode = LANG_MAP[this.language] || 'text/plain';
                this.cm.setOption('mode', mode);
            }
        }
    },
    async mounted() {
        if (this.highlight) {
            try {
                await loadCodeMirror();
                this._initCodeMirror();
                return;
            } catch (e) {
                this.error = e.message;
                console.warn('[ui-code-editor] CodeMirror 加载失败，回退 textarea', e);
            }
        }
        this._initTextarea();
    },
    beforeDestroy() {
        if (this.cm) { try { this.cm.toTextArea(); } catch (e) {} this.cm = null; }
    },
    methods: {
        _initCodeMirror() {
            const host = this.$el.querySelector('.sv-code-cm');
            if (!host || !window.CodeMirror) return;
            const ta = document.createElement('textarea');
            ta.value = this.modelValue || '';
            host.appendChild(ta);
            const mode = LANG_MAP[this.language] || 'text/plain';
            this.cm = window.CodeMirror.fromTextArea(ta, {
                mode,
                theme: this.cmTheme,
                lineNumbers: this.showLineNumbers,
                readOnly: this.readonly,
                lineWrapping: true,
                indentUnit: 2,
                tabSize: 2,
                viewportMargin: Infinity
            });
            this.cm.setSize('100%', '100%');
            this.cm.on('change', () => {
                const v = this.cm.getValue();
                this.$emit('change', v);
            });
            this.cm.on('keydown', (inst, e) => {
                if ((e.ctrlKey || e.metaKey) && e.key === 'Enter') {
                    e.preventDefault();
                    this.$emit('execute', this.cm.getValue());
                }
            });
            this.useCM = true;
        },
        _initTextarea() {
            const ta = this.$el.querySelector('.sv-code-textarea');
            if (!ta) return;
            ta.value = this.modelValue || '';
            this._updateNums();
            const fireInput = () => {
                this.$emit('change', ta.value);
                this._updateNums();
            };
            ta.addEventListener('input', fireInput);
            ta.addEventListener('scroll', () => {
                const nums = this.$el.querySelector('.sv-code-line-nums');
                if (nums) nums.scrollTop = ta.scrollTop;
            });
            ta.addEventListener('keydown', (e) => {
                if (e.key === 'Tab' && !this.readonly) {
                    e.preventDefault();
                    const s = ta.selectionStart, en = ta.selectionEnd;
                    ta.value = ta.value.substring(0, s) + '  ' + ta.value.substring(en);
                    ta.selectionStart = ta.selectionEnd = s + 2;
                    fireInput();
                }
                if ((e.ctrlKey || e.metaKey) && e.key === 'Enter') {
                    e.preventDefault();
                    this.$emit('execute', ta.value);
                }
            });
        },
        _updateNums() {
            const ta = this.$el.querySelector('.sv-code-textarea');
            if (!ta) return;
            this.lineCount = (ta.value.match(/\n/g) || []).length + 1;
            const nums = this.$el.querySelector('.sv-code-line-nums');
            if (nums) {
                let h = '';
                for (let i = 1; i <= this.lineCount; i++) h += '<div>' + i + '</div>';
                nums.innerHTML = h;
            }
        },
        format() { this.$emit('format', this.getValue()); },
        focus() {
            if (this.useCM && this.cm) { this.cm.focus(); return; }
            const ta = this.$el.querySelector('.sv-code-textarea'); if (ta) ta.focus();
        },
        getValue() {
            if (this.useCM && this.cm) return this.cm.getValue();
            const ta = this.$el.querySelector('.sv-code-textarea');
            return ta ? ta.value : '';
        },
        setValue(v) {
            if (this.useCM && this.cm) { this.cm.setValue(v || ''); return; }
            const ta = this.$el.querySelector('.sv-code-textarea');
            if (ta) { ta.value = v || ''; this._updateNums(); }
        }
    },
    template: `
    <div class="sv-code-editor" :class="['sv-code-' + theme, useCM ? 'sv-code-hl' : '']">
        <div v-if="showToolbar" class="sv-code-toolbar">
            <span class="sv-code-lang">{{language}}</span>
            <span v-if="useCM" class="sv-code-hl-tag">高亮已启用</span>
            <button class="sv-code-btn" @click="format"><ui-icon name="sparkle" :size="14" tone="brand"></ui-icon> 格式化</button>
        </div>
        <div class="sv-code-body" :style="{height}">
            <div v-if="useCM" class="sv-code-cm"></div>
            <template v-else>
                <div v-if="showLineNumbers" class="sv-code-line-nums"></div>
                <textarea class="sv-code-textarea" :readonly="readonly" spellcheck="false"></textarea>
            </template>
        </div>
    </div>`,
    style: `
    .sv-code-editor{display:flex;flex-direction:column;border-radius:10px;overflow:hidden;border:1px solid rgba(var(--ui-highlight-rgb),.3);font-family:'JetBrains Mono','Consolas',monospace}
    .sv-code-dark{background:var(--ui-ink);color:var(--ui-border)}
    .sv-code-light{background:var(--ui-bg);color:var(--ui-ink)}
    .sv-code-toolbar{display:flex;justify-content:space-between;align-items:center;padding:6px 12px;background:rgba(var(--ui-highlight-rgb),.12);font-size:12px;flex-shrink:0;gap:8px}
    .sv-code-lang{color:var(--ui-ink);font-weight:600;text-transform:uppercase;font-size:11px}
    .sv-code-hl-tag{color:var(--ui-success);font-size:10px}
    .sv-code-btn{background:rgba(var(--ui-highlight-rgb),.2);border:1px solid rgba(var(--ui-highlight-rgb),.4);color:var(--ui-ink);padding:2px 10px;border-radius:10px;cursor:pointer;font-size:11px}
    .sv-code-btn:hover{background:var(--ui-highlight);color:var(--ui-surface)}
    .sv-code-body{display:flex;flex:1;min-height:0;overflow:hidden;position:relative}
    .sv-code-line-nums{padding:10px 8px 10px 12px;background:rgba(255,255,255,.03);color:var(--ui-muted);text-align:right;user-select:none;font-size:13px;line-height:1.6;overflow:hidden;flex-shrink:0;min-width:44px}
    .sv-code-light .sv-code-line-nums{background:rgba(0,0,0,.03);color:var(--ui-muted)}
    .sv-code-textarea{flex:1;padding:10px 12px;background:transparent;border:none;outline:none;color:inherit;font-family:inherit;font-size:13px;line-height:1.6;resize:none;white-space:pre;overflow:auto;min-height:0;box-sizing:border-box}
    .sv-code-textarea::selection{background:rgba(var(--ui-highlight-rgb),.4)}
    .sv-code-cm{flex:1;min-height:0;width:100%;height:100%;overflow:hidden}
    .sv-code-cm .CodeMirror{height:100%;font-family:'JetBrains Mono','Consolas',monospace;font-size:13px;line-height:1.6;background:var(--ui-ink);color:var(--ui-border)}
    .sv-code-light .sv-code-cm .CodeMirror{background:var(--ui-bg);color:var(--ui-ink)}
    .sv-code-cm .CodeMirror-gutters{background:rgba(255,255,255,.03);border-right:1px solid rgba(var(--ui-highlight-rgb),.15)}
    `
};


const UiCodeBlock = {
    name: 'ui-code-block',
    props: {
        code: { type: String, default: '' },
        language: { type: String, default: '' },
        showLineNumbers: { type: Boolean, default: false },
        copyable: { type: Boolean, default: true },
        maxHeight: { type: String, default: '400px' },
        theme: { type: String, default: 'dark' }
    },
    data() { return { copied: false }; },
    computed: {
        lines() { return String(this.code || '').split('\n'); }
    },
    methods: {
        async copy() {
            try {
                if (navigator.clipboard && navigator.clipboard.writeText) {
                    await navigator.clipboard.writeText(this.code || '');
                } else {
                    const ta = document.createElement('textarea');
                    ta.value = this.code || '';
                    ta.style.position = 'fixed'; ta.style.left = '-9999px';
                    document.body.appendChild(ta); ta.select();
                    document.execCommand('copy');
                    document.body.removeChild(ta);
                }
                this.copied = true;
                this.$emit('copy', this.code);
                setTimeout(() => { this.copied = false; }, 1500);
            } catch (e) { console.warn('[UiCodeBlock] 复制失败', e); }
        }
    },
    template: `
    <div class="sv-codeblock" :class="'sv-cb-' + theme">
        <div class="sv-cb-header" v-if="copyable || language">
            <span class="sv-cb-lang" v-if="language">{{language}}</span>
            <button v-if="copyable" class="sv-cb-copy" @click="copy"><ui-icon :name="copied ? 'check' : 'clipboard'" :size="14" :tone="copied ? 'success' : ''"></ui-icon> {{copied ? '已复制' : '复制'}}</button>
        </div>
        <div class="sv-cb-body" :style="{maxHeight}">
            <div v-if="showLineNumbers" class="sv-cb-nums">
                <div v-for="(l, i) in lines" :key="i">{{i + 1}}</div>
            </div>
            <pre class="sv-cb-pre"><code>{{code}}</code></pre>
        </div>
    </div>`,
    style: `
    .sv-codeblock{border-radius:10px;overflow:hidden;font-family:'JetBrains Mono','Consolas',monospace;border:1px solid rgba(var(--ui-highlight-rgb),.2)}
    .sv-cb-dark{background:var(--ui-bg);color:var(--ui-ink)}
    .sv-cb-light{background:var(--ui-bg);color:var(--ui-ink)}
    .sv-cb-header{display:flex;justify-content:space-between;align-items:center;padding:6px 12px;background:rgba(var(--ui-highlight-rgb),.12);font-size:11px;flex-shrink:0}
    .sv-cb-lang{color:var(--ui-ink);font-weight:600;text-transform:uppercase}
    .sv-cb-copy{background:rgba(var(--ui-highlight-rgb),.2);border:1px solid rgba(var(--ui-highlight-rgb),.4);color:var(--ui-ink);padding:2px 10px;border-radius:10px;cursor:pointer;font-size:11px}
    .sv-cb-copy:hover{background:var(--ui-highlight);color:var(--ui-surface)}
    .sv-cb-body{display:flex;overflow:auto}
    .sv-cb-nums{padding:10px 8px 10px 12px;color:var(--ui-muted);text-align:right;user-select:none;font-size:12px;line-height:1.6;flex-shrink:0;border-right:1px solid rgba(255,255,255,.08)}
    .sv-cb-pre{margin:0;padding:10px 14px;font-size:12.5px;line-height:1.6;white-space:pre;overflow:auto;flex:1;color:inherit}
    .sv-cb-pre code{font-family:inherit;color:inherit}
    `
};


const UiTerminal = {
    name: 'ui-terminal',
    props: {
        content: { type: String, default: '' },
        autoScroll: { type: Boolean, default: true },
        height: { type: String, default: '300px' },
        title: { type: String, default: '终端输出' }
    },
    data() { return { lines: [] }; },
    watch: { content: { handler() { this._parse(); } } },
    mounted() { this._parse(); },
    methods: {
        _parse() {
            const raw = String(this.content || '');
            const parts = raw.split('\n');
            this.lines = parts.map(line => this._colorize(line));
            this.$nextTick(() => { if (this.autoScroll) this._scrollToBottom(); });
        },
        _escHtml(s) {
            return String(s).replace(/[&<>]/g, m => ({'&':'&amp;','<':'&lt;','>':'&gt;'}[m]));
        },
        _colorize(line) {
            const map = {
                '\x1b[30m': '#000000', '\x1b[31m': 'var(--ui-danger)', '\x1b[32m': 'var(--ui-success)',
                '\x1b[33m': 'var(--ui-warn)', '\x1b[34m': '#3b82f6', '\x1b[35m': '#a855f7',
                '\x1b[36m': '#06b6d4', '\x1b[37m': 'var(--ui-surface)', '\x1b[90m': 'var(--ui-muted)'
            };
            const reset = '\x1b[0m';
            let html = '';
            let inColor = false;
            let i = 0;
            while (i < line.length) {
                if (line[i] === '\x1b' && line[i + 1] === '[') {
                    const end = line.indexOf('m', i + 2);
                    if (end > -1) {
                        const code = line.substring(i, end + 1);
                        if (code === reset || code === '\x1b[39m' || code === '\x1b[0m') {
                            if (inColor) { html += '</span>'; inColor = false; }
                        } else if (map[code]) {
                            if (inColor) html += '</span>';
                            html += '<span style="color:' + map[code] + '">';
                            inColor = true;
                        }
                        i = end + 1;
                        continue;
                    }
                }
                html += this._escHtml(line[i]);
                i++;
            }
            if (inColor) html += '</span>';
            return html;
        },
        _scrollToBottom() {
            const el = this.$el.querySelector('.sv-terminal-body');
            if (el) el.scrollTop = el.scrollHeight;
        }
    },
    template: `
    <div class="sv-terminal">
        <div class="sv-terminal-header">
            <span class="sv-terminal-dot red"></span>
            <span class="sv-terminal-dot yellow"></span>
            <span class="sv-terminal-dot green"></span>
            <span class="sv-terminal-title">{{title}}</span>
        </div>
        <div class="sv-terminal-body" :style="{height, overflow: 'auto'}">
            <div v-for="(l, i) in lines" :key="i" class="sv-terminal-line"><span v-html="l"></span></div>
            <div v-if="!lines.length" class="sv-terminal-empty">（空）</div>
        </div>
    </div>`,
    style: `
    .sv-terminal{border-radius:10px;overflow:hidden;background:var(--ui-surface);border:1px solid var(--ui-border);font-family:'JetBrains Mono','Consolas',monospace}
    .sv-terminal-header{display:flex;align-items:center;gap:6px;padding:8px 12px;background:var(--ui-topbar);border-bottom:1px solid var(--ui-border)}
    .sv-terminal-dot{width:10px;height:10px;border-radius:50%}
    .sv-terminal-dot.red{background:var(--ui-danger)}
    .sv-terminal-dot.yellow{background:var(--ui-warn)}
    .sv-terminal-dot.green{background:var(--ui-success)}
    .sv-terminal-title{color:var(--ui-muted);font-size:12px;margin-left:auto}
    .sv-terminal-body{padding:10px 14px;color:var(--ui-success);font-size:12.5px;line-height:1.55;white-space:pre-wrap;word-break:break-all}
    .sv-terminal-line{min-height:1.55em}
    .sv-terminal-empty{color:var(--ui-muted);text-align:center;padding:20px;font-style:italic}
    `
};


const UiJsonViewer = {
    name: 'ui-json-viewer',
    props: {
        value: { type: [Object, Array, String, Number, Boolean], default: null },
        indent: { type: Number, default: 2 },
        maxHeight: { type: String, default: '400px' },
        theme: { type: String, default: 'dark' }
    },
    computed: {
        parsed() {
            if (typeof this.value === 'string') {
                try { return JSON.parse(this.value); } catch (e) { return this.value; }
            }
            return this.value;
        },
        rendered() {
            try { return JSON.stringify(this.parsed, null, this.indent); }
            catch (e) { return String(this.parsed); }
        }
    },
    template: `
    <div class="sv-json" :class="'sv-json-' + theme" :style="{maxHeight, overflow: 'auto'}">
        <pre class="sv-json-pre">{{rendered}}</pre>
    </div>`,
    style: `
    .sv-json{border-radius:10px;font-family:'JetBrains Mono','Consolas',monospace;border:1px solid rgba(var(--ui-highlight-rgb),.2)}
    .sv-json-dark{background:var(--ui-bg);color:var(--ui-ink)}
    .sv-json-light{background:var(--ui-bg);color:var(--ui-ink)}
    .sv-json-pre{margin:0;padding:12px 16px;font-size:12.5px;line-height:1.6;white-space:pre-wrap;word-break:break-all;color:inherit}
    `
};


const UiMarkdown = {
    name: 'ui-markdown',
    props: {
        content: { type: String, default: '' },
        useMarked: { type: Boolean, default: true },
        sanitize: { type: Boolean, default: true }
    },
    data() { return { html: '', ready: false, fallback: false }; },
    async mounted() {
        if (this.useMarked) {
            try {
                await loadMarked();
                this.ready = true;
            } catch (e) {
                console.warn('[ui-markdown] marked 加载失败，使用内置渲染', e);
                this.fallback = true;
                this.ready = true;
            }
        } else {
            this.fallback = true;
            this.ready = true;
        }
        this._render();
    },
    watch: { content() { this._render(); } },
    methods: {
        _render() {
            if (!this.content) { this.html = ''; return; }
            if (this.ready && !this.fallback && window.marked) {
                try {
                    const marked = window.marked;
                    const opts = { breaks: true, gfm: true };
                    let out;
                    if (typeof marked.parse === 'function') out = marked.parse(this.content, opts);
                    else if (typeof marked === 'function') out = marked(this.content, opts);
                    else out = this._simpleRender(this.content);
                    if (this.sanitize) out = out.replace(/<script\b[^<]*(?:(?!<\/script>)<[^<]*)*<\/script>/gi, '');
                    this.html = out;
                    return;
                } catch (e) {
                    console.warn('[ui-markdown] marked 渲染失败，使用内置渲染', e);
                }
            }
            this.html = this._simpleRender(this.content);
        },
        _simpleRender(md) {
            let s = String(md || '');
            
            s = s.replace(/```([\w-]*)\n([\s\S]*?)```/g, (_, lang, code) => {
                const esc = code.replace(/[&<>]/g, m => ({'&':'&amp;','<':'&lt;','>':'&gt;'}[m]));
                return '<pre class="md-pre"><code class="md-code-' + lang + '">' + esc + '</code></pre>';
            });
            
            s = s.replace(/^###### (.+)$/gm, '<h6>$1</h6>')
                 .replace(/^##### (.+)$/gm, '<h5>$1</h5>')
                 .replace(/^#### (.+)$/gm, '<h4>$1</h4>')
                 .replace(/^### (.+)$/gm, '<h3>$1</h3>')
                 .replace(/^## (.+)$/gm, '<h2>$1</h2>')
                 .replace(/^# (.+)$/gm, '<h1>$1</h1>');
            
            s = s.replace(/\*\*(.+?)\*\*/g, '<strong>$1</strong>')
                 .replace(/\*(.+?)\*/g, '<em>$1</em>')
                 .replace(/~~(.+?)~~/g, '<del>$1</del>')
                 .replace(/`([^`]+)`/g, '<code class="md-inline">$1</code>')
                 .replace(/\[([^\]]+)\]\(([^)]+)\)/g, '<a href="$2" target="_blank">$1</a>');
            
            s = s.replace(/^- (.+)$/gm, '<li>$1</li>');
            s = s.replace(/(<li>[\s\S]*?<\/li>)(?!\s*<li>)/g, '<ul>$1</ul>');
            
            s = s.split(/\n\n+/).map(p => {
                p = p.trim(); if (!p) return '';
                if (/^<(h\d|ul|ol|pre|blockquote|table)/.test(p)) return p;
                return '<p>' + p.replace(/\n/g, '<br>') + '</p>';
            }).join('\n');
            return s;
        }
    },
    template: `<div class="sv-markdown" v-html="html"></div>`,
    style: `
    .sv-markdown{font-size:14px;line-height:1.7;color:var(--ui-ink);word-break:break-word}
    .sv-markdown h1,.sv-markdown h2,.sv-markdown h3,.sv-markdown h4,.sv-markdown h5,.sv-markdown h6{color:var(--ui-ink);margin:16px 0 8px;font-weight:600}
    .sv-markdown h1{font-size:24px}.sv-markdown h2{font-size:20px}.sv-markdown h3{font-size:18px}.sv-markdown h4{font-size:16px}
    .sv-markdown p{margin:8px 0}
    .sv-markdown ul,.sv-markdown ol{padding-left:24px;margin:8px 0}
    .sv-markdown li{margin:4px 0}
    .sv-markdown code.md-inline{background:rgba(var(--ui-highlight-rgb),.1);color:var(--ui-ink);padding:1px 6px;border-radius:4px;font-family:'JetBrains Mono',monospace;font-size:12px}
    .sv-markdown pre.md-pre{background:var(--ui-bg);color:var(--ui-ink);border:1px solid var(--ui-border);padding:12px 16px;border-radius:var(--ui-radius-sm);overflow-x:auto;margin:12px 0;font-family:var(--ui-mono),monospace;font-size:12.5px;line-height:1.6}
    .sv-markdown pre.md-pre code{color:inherit;background:none;padding:0}
    .sv-markdown a{color:var(--ui-ink);text-decoration:none}
    .sv-markdown a:hover{text-decoration:underline}
    .sv-markdown strong{color:var(--ui-ink);font-weight:600}
    .sv-markdown blockquote{border-left:3px solid var(--ui-highlight);padding-left:12px;color:var(--ui-muted);margin:12px 0}
    .sv-markdown table{border-collapse:collapse;margin:12px 0;width:100%;font-size:13px}
    .sv-markdown table th,.sv-markdown table td{border:1px solid var(--ui-border);padding:6px 10px;text-align:left}
    .sv-markdown table th{background:rgba(var(--ui-highlight-rgb),.06);color:var(--ui-ink);font-weight:600}
    .sv-markdown input[type="checkbox"]{margin-right:4px}
    `
};
__e.loadCodeMirror = loadCodeMirror;
__e.loadMarked = loadMarked;
__e.UiCodeEditor = UiCodeEditor;
__e.UiCodeBlock = UiCodeBlock;
__e.UiTerminal = UiTerminal;
__e.UiJsonViewer = UiJsonViewer;
__e.UiMarkdown = UiMarkdown;
return __e;
})());

__registry.set("face/ui/interactive.js", (() => {
'use strict';
const __e = {};
const UiContextMenu = {
    name: 'ui-context-menu',
    props: {
        visible: { type: Boolean, default: false },
        x: { type: Number, default: 0 },
        y: { type: Number, default: 0 },
        items: { type: Array, default: () => [] }
    },
    methods: {
        close() { this.$emit('close'); },
        pick(it) {
            if (it.disabled || it.divider) return;
            this.$emit('select', it);
            this.close();
        }
    },
    template: `
    <div v-if="visible" class="sv-ctx-mask" @mousedown="close">
        <div class="sv-ctx" :style="{left: x + 'px', top: y + 'px'}" @mousedown.stop>
            <div v-for="(it, i) in items" :key="i"
                 :class="['sv-ctx-item', it.danger ? 'sv-ctx-danger' : '', it.disabled ? 'sv-ctx-disabled' : '', it.divider ? 'sv-ctx-divider' : '']"
                 @click="pick(it)">
                <ui-icon v-if="it.icon && !it.divider" :name="it.icon" :size="14" class="sv-ctx-icon"></ui-icon>
                <span v-if="!it.divider">{{it.label}}</span>
            </div>
        </div>
    </div>`,
    style: `
    .sv-ctx-mask{position:fixed;inset:0;z-index:100000;background:transparent}
    .sv-ctx{position:fixed;background:var(--ui-surface);border-radius:10px;box-shadow:0 8px 32px rgba(0,0,0,.18);border:1px solid rgba(var(--ui-highlight-rgb),.15);padding:4px 0;min-width:160px;max-width:280px;animation:sv-ctx-in .12s ease}
    @keyframes sv-ctx-in{from{opacity:0;transform:scale(.96)}to{opacity:1;transform:scale(1)}}
    .sv-ctx-item{padding:8px 16px;cursor:pointer;font-size:13px;color:var(--ui-ink);display:flex;align-items:center;gap:8px;transition:.1s}
    .sv-ctx-item:hover{background:rgba(var(--ui-highlight-rgb),.1);color:var(--ui-ink)}
    .sv-ctx-icon{flex:0 0 auto}
    .sv-ctx-danger{color:var(--ui-danger)}
    .sv-ctx-danger:hover{background:rgba(239,68,68,.1);color:var(--ui-danger)}
    .sv-ctx-disabled{opacity:.4;cursor:not-allowed;pointer-events:none}
    .sv-ctx-divider{height:1px;padding:0;margin:4px 0;background:var(--ui-border);cursor:default}
    .sv-ctx-divider:hover{background:var(--ui-border)}
    `
};

const UiPopconfirm = {
    name: 'ui-popconfirm',
    props: {
        title: { type: String, default: '确定执行该操作？' },
        confirmText: { type: String, default: '确定' },
        cancelText: { type: String, default: '取消' },
        type: { type: String, default: 'warning' }
    },
    data() { return { show: false }; },
    computed: {
        icon() {
            return this.type === 'warning' ? 'alert' : this.type === 'error' ? 'x-circle' : 'bulb';
        },
        tone() {
            return this.type === 'warning' ? 'warn' : this.type === 'error' ? 'danger' : 'brand';
        }
    },
    methods: {
        onConfirm() { this.show = false; this.$emit('confirm'); },
        onCancel() { this.show = false; this.$emit('cancel'); }
    },
    template: `
    <span class="sv-popconfirm-wrap">
        <span class="sv-popconfirm-trigger" @click="show = !show"><slot></slot></span>
        <span v-if="show" class="sv-popconfirm">
            <span class="sv-popconfirm-title">
                <ui-icon :name="icon" :size="16" :tone="tone" class="sv-popconfirm-icon"></ui-icon>
                <span>{{title}}</span>
            </span>
            <span class="sv-popconfirm-actions">
                <button class="sv-popconfirm-btn sv-popconfirm-cancel" @click="onCancel">{{cancelText}}</button>
                <button class="sv-popconfirm-btn sv-popconfirm-ok" @click="onConfirm">{{confirmText}}</button>
            </span>
        </span>
    </span>`,
    style: `
    .sv-popconfirm-wrap{position:relative;display:inline-block}
    .sv-popconfirm{position:absolute;top:100%;right:0;margin-top:6px;background:var(--ui-surface);border:1px solid rgba(var(--ui-highlight-rgb),.2);border-radius:10px;padding:12px 14px;font-size:13px;box-shadow:0 8px 24px rgba(0,0,0,.12);z-index:9999;min-width:180px;max-width:280px;animation:sv-pop-in .12s ease}
    @keyframes sv-pop-in{from{opacity:0;transform:translateY(-4px)}to{opacity:1;transform:translateY(0)}}
    .sv-popconfirm-title{display:flex;gap:6px;align-items:flex-start;color:var(--ui-ink);line-height:1.5;margin-bottom:10px}
    .sv-popconfirm-icon{flex-shrink:0}
    .sv-popconfirm-actions{display:flex;justify-content:flex-end;gap:8px}
    .sv-popconfirm-btn{padding:4px 12px;border-radius:6px;font-size:12px;cursor:pointer;border:1px solid var(--ui-border);background:var(--ui-surface)}
    .sv-popconfirm-cancel{color:var(--ui-muted)}
    .sv-popconfirm-cancel:hover{background:var(--ui-bg)}
    .sv-popconfirm-ok{background:var(--ui-highlight);color:var(--ui-surface);border-color:var(--ui-highlight)}
    .sv-popconfirm-ok:hover{background:var(--ui-highlight)}
    `
};
__e.UiContextMenu = UiContextMenu;
__e.UiPopconfirm = UiPopconfirm;
return __e;
})());

__registry.set("face/ui/chat.js", (() => {
'use strict';
const __e = {};
const UiChatMessage = {
    name: 'ui-chat-message',
    props: {
        role: { type: String, default: 'assistant' },
        content: { type: String, default: '' },
        avatar: { type: String, default: '' },
        loading: { type: Boolean, default: false }
    },
    computed: {
        displayAvatar() {
            return this.role === 'user' ? 'user' : 'sparkle';
        }
    },
    template: `
    <div class="sv-chat-msg" :class="'sv-chat-' + role">
        <div class="sv-chat-avatar"><img v-if="avatar" :src="avatar" alt="" /><ui-icon v-else :name="displayAvatar" :size="20"></ui-icon></div>
        <div class="sv-chat-bubble">
            <span v-if="loading" class="sv-chat-loading">思考中<span class="sv-chat-dots">...</span></span>
            <span v-else>{{content}}</span>
        </div>
    </div>`,
    style: `
    .sv-chat-msg{display:flex;gap:10px;margin:10px 0;max-width:88%}
    .sv-chat-user{align-self:flex-end;flex-direction:row-reverse}
    .sv-chat-assistant{align-self:flex-start}
    .sv-chat-avatar{width:36px;height:36px;border-radius:50%;background:linear-gradient(135deg,var(--ui-surface),var(--ui-bg));box-shadow:0 2px 8px rgba(var(--ui-highlight-rgb),.2);display:flex;align-items:center;justify-content:center;flex-shrink:0;overflow:hidden}
    .sv-chat-avatar img{width:100%;height:100%;object-fit:cover}
    .sv-chat-user .sv-chat-avatar{background:var(--ui-bg);color:var(--ui-ink);border:1px solid var(--ui-highlight)}
    .sv-chat-assistant .sv-chat-avatar{background:var(--ui-bg);color:var(--ui-ink);border:1px solid var(--ui-highlight)}
    .sv-chat-bubble{padding:10px 14px;border-radius:16px;font-size:14px;line-height:1.55;background:var(--ui-surface);color:var(--ui-ink);box-shadow:0 1px 3px rgba(0,0,0,.06);word-break:break-word;white-space:pre-wrap}
    .sv-chat-user .sv-chat-bubble{background:var(--ui-bg);color:var(--ui-ink);border:1px solid var(--ui-highlight);border-top-right-radius:4px}
    .sv-chat-assistant .sv-chat-bubble{background:var(--ui-bg);color:var(--ui-ink);border-top-left-radius:4px}
    .sv-chat-loading{color:var(--ui-ink);font-style:italic}
    .sv-chat-dots{animation:sv-chat-dots 1.5s steps(4,end) infinite}
    @keyframes sv-chat-dots{0%,20%{opacity:0}40%{opacity:.5}60%{opacity:.8}80%,100%{opacity:1}}
    `
};

const UiChatInput = {
    name: 'ui-chat-input',
    props: {
        modelValue: { type: String, default: '' },
        placeholder: { type: String, default: '输入你的问题...' },
        disabled: { type: Boolean, default: false },
        loading: { type: Boolean, default: false }
    },
    methods: {
        onInput(e) { this.$emit('change', e.target.value); },
        onKeydown(e) {
            if (e.key === 'Enter' && !e.shiftKey) {
                e.preventDefault();
                this.send();
            }
        },
        send() {
            if (this.loading || this.disabled) return;
            if (!String(this.modelValue || '').trim()) return;
            this.$emit('send', this.modelValue);
        }
    },
    template: `
    <div class="sv-chat-input">
        <textarea class="sv-chat-textarea" :value="modelValue" :placeholder="placeholder" :disabled="disabled || loading" @input="onInput" @keydown="onKeydown" rows="2"></textarea>
        <button class="sv-chat-send" :disabled="disabled || loading" @click="send"><ui-icon v-if="loading" name="spinner" :size="15"></ui-icon><span v-else>发送</span></button>
    </div>`,
    style: `
    .sv-chat-input{display:flex;gap:10px;padding:12px 16px;border-top:1px solid rgba(var(--ui-highlight-rgb),.15);background:rgba(255,255,255,.6)}
    .sv-chat-textarea{flex:1;padding:8px 12px;border:1px solid rgba(var(--ui-highlight-rgb),.3);border-radius:12px;background:var(--ui-surface);font-size:14px;font-family:inherit;resize:none;outline:none;transition:.15s;box-sizing:border-box}
    .sv-chat-textarea:focus{border-color:var(--ui-highlight);box-shadow:0 0 0 3px rgba(var(--ui-highlight-rgb),.1)}
    .sv-chat-textarea:disabled{background:var(--ui-bg);cursor:not-allowed}
    .sv-chat-send{padding:0 22px;min-height:36px;background:var(--ui-highlight);color:var(--ui-surface);border:none;border-radius:24px;cursor:pointer;font-size:14px;font-weight:500;transition:.15s;flex-shrink:0;display:inline-flex;align-items:center;justify-content:center}
    .sv-chat-send:hover:not(:disabled){background:var(--ui-highlight)}
    .sv-chat-send:disabled{opacity:.5;cursor:not-allowed}
    `
};

const UiChat = {
    name: 'ui-chat',
    props: {
        messages: { type: Array, default: () => [] },
        loading: { type: Boolean, default: false },
        readonly: { type: Boolean, default: false },
        placeholder: { type: String, default: '输入你的问题...' },
        height: { type: String, default: '100%' }
    },
    data() { return { inputText: '' }; },
    watch: {
        messages: {
            handler() { this.$nextTick(() => this.scrollToBottom()); },
            deep: true
        }
    },
    mounted() { this.scrollToBottom(); },
    methods: {
        scrollToBottom() {
            const el = this.$el.querySelector('.sv-chat-messages');
            if (el) el.scrollTop = el.scrollHeight;
        },
        onInputChange(v) { this.inputText = v; },
        onSend() {
            const txt = this.inputText;
            if (!txt || !txt.trim()) return;
            this.inputText = '';
            this.$emit('send', txt);
        }
    },
    template: `
    <div class="sv-chat" :style="{height}">
        <div class="sv-chat-messages">
            <div v-for="(m, i) in messages" :key="i">
                <ui-chat-message :role="m.role || 'assistant'" :content="m.content || ''" :avatar="m.avatar || ''"></ui-chat-message>
            </div>
            <div v-if="loading"><ui-chat-message role="assistant" :loading="true"></ui-chat-message></div>
            <div v-if="!messages.length && !loading" class="sv-chat-empty"><ui-icon name="chat" :size="28" tone="muted"></ui-icon><div>开始你的对话吧</div></div>
        </div>
        <ui-chat-input v-if="!readonly" :model-value="inputText" :placeholder="placeholder" :loading="loading" @change="onInputChange" @send="onSend"></ui-chat-input>
    </div>`,
    style: `
    .sv-chat{display:flex;flex-direction:column;background:rgba(255,255,255,.4);border-radius:12px;overflow:hidden;min-height:300px}
    .sv-chat-messages{flex:1;overflow-y:auto;padding:16px 20px;display:flex;flex-direction:column}
    .sv-chat-empty{text-align:center;color:var(--ui-muted);padding:40px 20px;font-size:14px;display:flex;flex-direction:column;align-items:center;gap:10px}
    `
};
__e.UiChatMessage = UiChatMessage;
__e.UiChatInput = UiChatInput;
__e.UiChat = UiChat;
return __e;
})());

__registry.set("face/ui/file.js", (() => {
'use strict';
const __e = {};
const { validateFiles } = __mod("face/shared/file.js");
const { resolveIcon } = __mod("face/core/icons.js");

const UiFileCard = {
    name: 'ui-file-card',
    props: {
        name: { type: String, default: '' },
        isDir: { type: Boolean, default: false },
        size: { type: Number, default: 0 },
        modified: { type: String, default: '' },
        icon: { type: String, default: '' },
        thumb: { type: String, default: '' },
        meta: { type: String, default: '' },
        showDownload: { type: Boolean, default: true },
        showDelete: { type: Boolean, default: true }
    },
    computed: {
        displayIcon() {
            if (this.isDir) return 'folder-open';
            if (this.icon) return this.icon;
            const n = String(this.name || '').toLowerCase();
            if (/\.(png|jpe?g|gif|svg|webp|bmp|ico)$/.test(n)) return 'image';
            if (/\.(pdf|md|markdown)$/.test(n)) return 'file-text';
            if (/\.(sql)$/.test(n)) return 'database';
            if (/\.(jar)$/.test(n)) return 'plug';
            if (/\.(json)$/.test(n)) return 'layers';
            if (/\.(html?|htm)$/.test(n)) return 'web';
            return 'file';
        },
        sizeText() {
            if (this.isDir) return '目录';
            if (!this.size) return '';
            if (this.size < 1024) return this.size + ' B';
            if (this.size < 1048576) return (this.size / 1024).toFixed(1) + ' KB';
            return (this.size / 1048576).toFixed(1) + ' MB';
        }
    },
    template: `
    <div class="sv-file-card" :class="{'is-dir': isDir}" @dblclick="$emit('open')">
        <div class="sv-file-thumb">
            <img v-if="thumb && !isDir" :src="thumb" class="sv-file-img" @error="thumbError" />
            <div v-else class="sv-file-icon"><ui-icon :name="displayIcon" :size="36"></ui-icon></div>
        </div>
        <div class="sv-file-info">
            <div class="sv-file-name" :title="name">{{name}}</div>
            <div class="sv-file-meta">{{meta || (sizeText + (modified ? ' · ' + modified : ''))}}</div>
        </div>
        <div class="sv-file-actions">
            <button v-if="!isDir && showDownload" class="sv-file-act" title="下载" @click.stop="$emit('download')"><ui-icon name="download" :size="14"></ui-icon></button>
            <button v-if="showDelete" class="sv-file-act sv-file-danger" title="删除" @click.stop="$emit('delete')"><ui-icon name="trash" :size="14"></ui-icon></button>
        </div>
    </div>`,
    methods: {
        thumbError(e) {
            e.target.style.display = 'none';
            const icon = document.createElement('div');
            icon.className = 'sv-file-icon';
            icon.innerHTML = resolveIcon(this.displayIcon);
            e.target.parentNode.appendChild(icon);
        }
    },
    style: `
    .sv-file-card{background:var(--ui-surface);border:1px solid rgba(var(--ui-highlight-rgb),.2);border-radius:14px;overflow:hidden;display:flex;flex-direction:column;transition:.15s;user-select:none;cursor:pointer}
    .sv-file-card:hover{transform:translateY(-2px);box-shadow:0 8px 20px rgba(var(--ui-highlight-rgb),.15);border-color:var(--ui-highlight)}
    .sv-file-card.is-dir{border-style:dashed}
    .sv-file-thumb{width:100%;height:110px;display:flex;align-items:center;justify-content:center;background:var(--ui-bg);overflow:hidden}
    .sv-file-img{max-width:100%;max-height:100%;object-fit:cover}
    .sv-file-icon{display:flex;align-items:center;justify-content:center;color:var(--ui-ink)}
    .sv-file-card.is-dir .sv-file-icon{color:var(--ui-warn)}
    .sv-file-info{padding:10px 12px 4px}
    .sv-file-name{font-weight:600;font-size:13px;color:var(--ui-ink);white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
    .sv-file-meta{font-size:11px;color:var(--ui-muted);margin-top:4px;font-family:monospace}
    .sv-file-actions{display:flex;justify-content:flex-end;gap:6px;padding:6px 10px 10px}
    .sv-file-act{background:rgba(var(--ui-highlight-rgb),.08);border:1px solid rgba(var(--ui-highlight-rgb),.2);border-radius:8px;padding:3px 8px;cursor:pointer;font-size:12px;transition:.15s}
    .sv-file-act:hover{background:var(--ui-highlight);color:var(--ui-surface);border-color:var(--ui-highlight)}
    .sv-file-danger:hover{background:var(--ui-danger);border-color:var(--ui-danger)}
    `
};

const UiFileGrid = {
    name: 'ui-file-grid',
    props: {
        items: { type: Array, default: () => [] },
        emptyText: { type: String, default: '此目录为空' },
        minWidth: { type: Number, default: 180 }
    },
    template: `
    <div class="sv-file-grid" :style="{gridTemplateColumns: 'repeat(auto-fill, minmax(' + minWidth + 'px, 1fr))'}">
        <ui-file-card v-for="(it, i) in items" :key="i"
            :name="it.name || it.displayName || ''"
            :is-dir="!!(it.isDirectory || it.isDir)"
            :size="it.size || 0"
            :modified="it.modified || ''"
            :icon="it.icon || ''"
            :thumb="it.thumb || it.previewUrl || ''"
            :meta="it.meta || ''"
            :show-download="it.showDownload !== false"
            :show-delete="it.showDelete !== false"
            @open="$emit('open', it)"
            @download="$emit('download', it)"
            @delete="$emit('delete', it)"></ui-file-card>
        <div v-if="!items.length" class="sv-file-empty"><ui-icon name="archive" :size="28" tone="muted"></ui-icon><div>{{emptyText}}</div></div>
    </div>`,
    style: `
    .sv-file-grid{display:grid;gap:16px}
    .sv-file-empty{grid-column:1/-1;text-align:center;padding:40px 20px;color:var(--ui-muted);font-size:13px}
    `
};

const UiDropZone = {
    name: 'ui-drop-zone',
    props: {
        accept: { type: String, default: '' },
        multiple: { type: Boolean, default: false },
        maxSize: { type: Number, default: 0 },
        hint: { type: String, default: '点击或拖拽文件到此处' }
    },
    data() { return { dragOver: false, files: [] }; },
    methods: {
        onClick() {
            const input = this.$el.querySelector('input[type="file"]');
            if (input) input.click();
        },
        onPick(e) {
            this._handleFiles(Array.from(e.target.files || []));
            e.target.value = '';
        },
        onDragOver(e) { e.preventDefault(); this.dragOver = true; },
        onDragLeave(e) { e.preventDefault(); this.dragOver = false; },
        onDrop(e) {
            e.preventDefault();
            this.dragOver = false;
            this._handleFiles(Array.from(e.dataTransfer.files || []));
        },
        _handleFiles(files) {
            const { valid, errors } = validateFiles(files, {
                accept: this.accept,
                maxSize: this.maxSize,
                multiple: this.multiple
            });
            errors.forEach(err => this.$emit('error', err));
            if (valid.length) {
                this.files = valid;
                this.$emit('change', valid);
            }
        },
        remove(i) {
            this.files.splice(i, 1);
            this.$emit('change', this.files.slice());
        }
    },
    template: `
    <div class="sv-dropzone-wrap">
        <div class="sv-dropzone" :class="{'drag-over': dragOver}" @click="onClick" @dragover="onDragOver" @dragleave="onDragLeave" @drop="onDrop">
            <input type="file" style="display:none" :accept="accept" :multiple="multiple" @change="onPick" />
            <div class="sv-dropzone-icon"><ui-icon name="upload" :size="36" tone="brand"></ui-icon></div>
            <div class="sv-dropzone-hint">{{hint}}</div>
            <div class="sv-dropzone-sub" v-if="accept">支持格式：{{accept}}</div>
        </div>
        <ul v-if="files.length" class="sv-dropzone-list">
            <li v-for="(f, i) in files" :key="i">
                <span class="sv-dropzone-fname">{{f.name}}</span>
                <span class="sv-dropzone-fsize">{{(f.size/1024).toFixed(1)}} KB</span>
                <span class="sv-dropzone-x" @click.stop="remove(i)"><ui-icon name="close" :size="14"></ui-icon></span>
            </li>
        </ul>
    </div>`,
    style: `
    .sv-dropzone-wrap{}
    .sv-dropzone{border:2px dashed rgba(var(--ui-highlight-rgb),.35);border-radius:14px;padding:28px 20px;text-align:center;cursor:pointer;transition:.15s;background:var(--ui-bg)}
    .sv-dropzone:hover{border-color:var(--ui-highlight);background:var(--ui-bg)}
    .sv-dropzone.drag-over{border-color:var(--ui-highlight);background:var(--ui-bg);transform:scale(1.01)}
    .sv-dropzone-icon{margin-bottom:8px;display:flex;justify-content:center}
    .sv-dropzone-hint{color:var(--ui-ink);font-weight:600;font-size:13px}
    .sv-dropzone-sub{color:var(--ui-muted);font-size:11px;margin-top:4px}
    .sv-dropzone-list{list-style:none;padding:0;margin:10px 0 0;background:var(--ui-bg);border-radius:10px}
    .sv-dropzone-list li{display:flex;align-items:center;gap:10px;padding:6px 12px;border-bottom:1px solid var(--ui-bg);font-size:12.5px}
    .sv-dropzone-list li:last-child{border-bottom:none}
    .sv-dropzone-fname{flex:1;color:var(--ui-ink);overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
    .sv-dropzone-fsize{color:var(--ui-muted);font-family:monospace;font-size:11px}
    .sv-dropzone-x{color:var(--ui-danger);cursor:pointer}
    `
};

const UiImage = {
    name: 'ui-image',
    props: {
        src: { type: String, default: '' },
        alt: { type: String, default: '' },
        width: { type: String, default: '100%' },
        height: { type: String, default: 'auto' },
        preview: { type: Boolean, default: true },
        borderRadius: { type: String, default: '8px' }
    },
    methods: {
        onClick() {
            if (this.preview && this.src) this.$emit('preview', this.src);
        }
    },
    template: `
    <img :src="src" :alt="alt"
         :style="{width, height, borderRadius, cursor: preview ? 'zoom-in' : 'default', objectFit: 'cover'}"
         @click="onClick" @error="$emit('error', $event)" />`
};

const UiImagePreview = {
    name: 'ui-image-preview',
    props: {
        src: { type: String, default: '' },
        visible: { type: Boolean, default: false }
    },
    methods: {
        close() { this.$emit('close'); }
    },
    template: `
    <div v-if="visible" class="sv-imgprev-mask" @click.self="close">
        <div class="sv-imgprev-inner">
            <img :src="src" class="sv-imgprev-img" />
            <button class="sv-imgprev-close" @click="close"><ui-icon name="close" :size="18"></ui-icon></button>
        </div>
    </div>`,
    style: `
    .sv-imgprev-mask{position:fixed;inset:0;background:rgba(0,0,0,.85);z-index:100002;display:flex;align-items:center;justify-content:center;padding:40px}
    .sv-imgprev-inner{position:relative;max-width:100%;max-height:100%}
    .sv-imgprev-img{max-width:100%;max-height:85vh;object-fit:contain;border-radius:8px}
    .sv-imgprev-close{position:absolute;top:-40px;right:0;width:32px;height:32px;background:rgba(255,255,255,.2);border:none;color:var(--ui-surface);border-radius:50%;cursor:pointer;display:flex;align-items:center;justify-content:center}
    .sv-imgprev-close:hover{background:var(--ui-danger)}
    `
};
__e.UiFileCard = UiFileCard;
__e.UiFileGrid = UiFileGrid;
__e.UiDropZone = UiDropZone;
__e.UiImage = UiImage;
__e.UiImagePreview = UiImagePreview;
return __e;
})());

__registry.set("face/ui/chart.js", (() => {
'use strict';
const __e = {};
let _echartsLoaded = false;
let _echartsLoading = null;

function loadECharts() {
    if (typeof window !== 'undefined' && window.echarts) return Promise.resolve(window.echarts);
    if (_echartsLoading) return _echartsLoading;
    _echartsLoading = new Promise((resolve, reject) => {
        const s = document.createElement('script');
        s.src = 'https://cdn.jsdelivr.net/npm/echarts@5.5.1/dist/echarts.min.js';
        s.onload = () => { _echartsLoaded = true; resolve(window.echarts); };
        s.onerror = () => reject(new Error('echarts 加载失败'));
        document.head.appendChild(s);
    });
    return _echartsLoading;
}

const UiChart = {
    name: 'ui-chart',
    props: {
        option: { type: Object, default: () => ({}) },
        height: { type: String, default: '320px' },
        width: { type: String, default: '100%' },
        theme: { type: String, default: '' },
        autoResize: { type: Boolean, default: true },
        loading: { type: Boolean, default: false },
        group: { type: String, default: '' }
    },
    data() { return { ready: false, error: '' }; },
    watch: {
        option: {
            handler(nv) { if (this.chart) this.chart.setOption(nv || {}, false); },
            deep: true
        },
        loading(nv) {
            if (!this.chart) return;
            if (nv) this.chart.showLoading();
            else this.chart.hideLoading();
        }
    },
    async mounted() {
        try {
            await loadECharts();
            this._initChart();
        } catch (e) {
            this.error = e.message;
            console.error('[ui-chart]', e);
        }
    },
    beforeDestroy() {
        if (this._ro) { try { this._ro.disconnect(); } catch (e) {} this._ro = null; }
        if (this.chart) { try { this.chart.dispose(); } catch (e) {} this.chart = null; }
    },
    methods: {
        _initChart() {
            const el = this.$el.querySelector('.sv-chart-inner');
            if (!el || !window.echarts) return;
            this.chart = window.echarts.init(el, this.theme || null);
            if (this.group) this.chart.group = this.group;
            this.chart.setOption(this.option || {}, true);
            if (this.loading) this.chart.showLoading();
            this.ready = true;
            if (this.autoResize && typeof ResizeObserver !== 'undefined') {
                this._ro = new ResizeObserver(() => this.resize());
                this._ro.observe(el);
            } else {
                this._onWinResize = () => this.resize();
                window.addEventListener('resize', this._onWinResize);
            }
        },
        resize() { if (this.chart) this.chart.resize(); },
        setOption(opt, notMerge) { if (this.chart) this.chart.setOption(opt || {}, !!notMerge); },
        getChart() { return this.chart; },
        clear() { if (this.chart) this.chart.clear(); }
    },
    template: `
    <div class="sv-chart" :style="{width, height}">
        <div class="sv-chart-inner" style="width:100%;height:100%"></div>
        <div v-if="error" class="sv-chart-error"><ui-icon name="x-circle" :size="16" tone="danger"></ui-icon> {{error}}</div>
    </div>`,
    style: `
    .sv-chart{position:relative;box-sizing:border-box}
    .sv-chart-inner{width:100%;height:100%}
    .sv-chart-error{position:absolute;inset:0;display:flex;align-items:center;justify-content:center;gap:6px;color:var(--ui-danger);font-size:13px;background:rgba(255,255,255,.85)}
    `
};
__e.loadECharts = loadECharts;
__e.UiChart = UiChart;
return __e;
})());

__registry.set("face/ui/date-picker.js", (() => {
'use strict';
const __e = {};
const UiDatePicker = {
    name: 'ui-date-picker',
    props: {
        modelValue: { type: String, default: '' },
        type: { type: String, default: 'date' },   
        placeholder: { type: String, default: '选择日期' },
        disabled: { type: Boolean, default: false },
        clearable: { type: Boolean, default: true },
        size: { type: String, default: 'default' },
        min: { type: String, default: '' },
        max: { type: String, default: '' }
    },
    computed: {
        inputType() {
            const map = { date: 'date', datetime: 'datetime-local', time: 'time', month: 'month', week: 'week' };
            return map[this.type] || 'date';
        },
        displayValue() {
            
            const v = this.modelValue || '';
            if (this.type === 'datetime' && v.includes(' ') && !v.includes('T')) {
                return v.replace(' ', 'T').slice(0, 16);
            }
            return v;
        }
    },
    methods: {
        onInput(e) {
            const v = e.target.value;
            this.$emit('update:modelValue', v);
            this.$emit('change', v);
        },
        clear() {
            this.$emit('update:modelValue', '');
            this.$emit('change', '');
        }
    },
    template: `
    <div class="sv-date-picker" :class="['sv-date-' + size, disabled ? 'sv-date-disabled' : '']">
        <input class="sv-date-input"
               :type="inputType"
               :value="displayValue"
               :placeholder="placeholder"
               :disabled="disabled"
               :min="min || undefined"
               :max="max || undefined"
               @input="onInput" />
        <span v-if="clearable && modelValue && !disabled" class="sv-date-clear" @click.stop="clear"><ui-icon name="close" :size="13"></ui-icon></span>
    </div>`,
    style: `
    .sv-date-picker{position:relative;display:inline-block;width:100%}
    .sv-date-input{width:100%;padding:6px 28px 6px 12px;border:1px solid var(--ui-border);border-radius:6px;background:var(--ui-surface);font-size:14px;outline:none;transition:.15s;box-sizing:border-box;font-family:inherit;color:var(--ui-ink)}
    .sv-date-input:focus{border-color:var(--ui-highlight);box-shadow:0 0 0 2px rgba(var(--ui-highlight-rgb),.15)}
    .sv-date-clear{position:absolute;right:8px;top:50%;transform:translateY(-50%);cursor:pointer;color:var(--ui-muted);display:inline-flex;align-items:center}
    .sv-date-clear:hover{color:var(--ui-danger)}
    .sv-date-small .sv-date-input{padding:3px 24px 3px 10px;font-size:12px}
    .sv-date-large .sv-date-input{padding:10px 28px 10px 16px;font-size:16px}
    .sv-date-disabled .sv-date-input{background:var(--ui-bg);cursor:not-allowed}
    `
};
__e.UiDatePicker = UiDatePicker;
return __e;
})());

__registry.set("face/ui/drag-canvas.js", (() => {
'use strict';
const __e = {};
const UiDragCanvas = {
    name: 'ui-drag-canvas',
    props: {
        elements: { type: Array, default: () => [] },   
        selectedId: { type: String, default: null },
        gridSize: { type: Number, default: 5 },
        snapEnabled: { type: Boolean, default: true },
        dropTypeKey: { type: String, default: 'application/x-builder-element' },
        gridBackground: { type: Boolean, default: true },
        canvasMinHeight: { type: String, default: '100%' }
    },
    data() { return { dragging: null }; },
    mounted() {
        this._onCanvasMouseDown = (e) => {
            
            if (e.target.classList.contains('sv-dc-canvas') ||
                e.target.classList.contains('sv-dc-canvas-inner')) {
                this.$emit('select', null);
            }
        };
        this.$el.addEventListener('mousedown', this._onCanvasMouseDown);
    },
    beforeDestroy() {
        this.$el.removeEventListener('mousedown', this._onCanvasMouseDown);
    },
    methods: {
        _snap(v) {
            if (!this.snapEnabled) return v;
            return Math.round(v / this.gridSize) * this.gridSize;
        },
        onDragOver(e) {
            e.preventDefault();
            e.dataTransfer.dropEffect = 'copy';
        },
        onDrop(e) {
            e.preventDefault();
            const raw = e.dataTransfer.getData(this.dropTypeKey);
            if (!raw) return;
            let payload;
            try { payload = JSON.parse(raw); } catch (err) { return; }
            const canvas = this.$el.querySelector('.sv-dc-canvas');
            const rect = canvas.getBoundingClientRect();
            const x = this._snap(e.clientX - rect.left + canvas.scrollLeft - 10);
            const y = this._snap(e.clientY - rect.top + canvas.scrollTop - 10);
            this.$emit('add', { payload, x, y });
        },
        onElementDown(e, el) {
            if (e.button !== 0) return;
            e.stopPropagation();
            this.$emit('select', el.id);

            const startX = e.clientX;
            const startY = e.clientY;
            const originX = el.x || 0;
            const originY = el.y || 0;
            let moved = false;

            const move = (ev) => {
                const dx = ev.clientX - startX;
                const dy = ev.clientY - startY;
                if (!moved && Math.abs(dx) + Math.abs(dy) < 3) return;
                moved = true;
                const nx = this._snap(originX + dx);
                const ny = this._snap(originY + dy);
                this.$emit('drag', { id: el.id, x: nx, y: ny });
            };
            const up = (ev) => {
                document.removeEventListener('mousemove', move);
                document.removeEventListener('mouseup', up);
                if (!moved) return;
                const dx = ev.clientX - startX;
                const dy = ev.clientY - startY;
                const nx = this._snap(originX + dx);
                const ny = this._snap(originY + dy);
                this.$emit('move', { id: el.id, x: nx, y: ny });
            };
            document.addEventListener('mousemove', move);
            document.addEventListener('mouseup', up);
        }
    },
    template: `
    <div class="sv-drag-canvas"
         :class="{'sv-dc-grid-bg': gridBackground}"
         @dragover="onDragOver" @drop="onDrop">
        <div class="sv-dc-canvas" :style="{minHeight: canvasMinHeight, height: '100%'}">
            <div class="sv-dc-canvas-inner" style="position:relative;min-height:100%">
                <div v-for="(el, idx) in elements" :key="el.id || idx"
                     class="sv-dc-element"
                     :class="{'sv-dc-selected': el.id === selectedId}"
                     :style="{position:'absolute', left: (el.x||0) + 'px', top: (el.y||0) + 'px'}"
                     @mousedown.stop="onElementDown($event, el)">
                    <slot name="item" :element="el" :index="idx" :selected="el.id === selectedId"></slot>
                </div>
                <div v-if="!elements.length" class="sv-dc-hint">从左侧拖拽元素到此区域</div>
            </div>
        </div>
    </div>`,
    style: `
    .sv-drag-canvas{position:relative;flex:1;overflow:hidden;background:rgba(255,255,255,.7);border:1px solid rgba(var(--ui-highlight-rgb),.2);border-radius:16px}
    .sv-dc-grid-bg .sv-dc-canvas{background-image:linear-gradient(rgba(var(--ui-highlight-rgb),.05) 1px,transparent 1px),linear-gradient(90deg,rgba(var(--ui-highlight-rgb),.05) 1px,transparent 1px);background-size:20px 20px}
    .sv-dc-canvas{position:relative;width:100%;overflow:auto}
    .sv-dc-element{cursor:move;user-select:none;outline:1px dashed transparent;transition:outline .1s}
    .sv-dc-element:hover{outline-color:rgba(var(--ui-highlight-rgb),.4)}
    .sv-dc-element.sv-dc-selected{outline:2px solid var(--ui-highlight);outline-offset:2px;box-shadow:0 0 0 4px rgba(var(--ui-highlight-rgb),.1)}
    .sv-dc-hint{position:absolute;top:50%;left:50%;transform:translate(-50%,-50%);color:var(--ui-muted);font-size:14px;pointer-events:none}
    `
};
__e.UiDragCanvas = UiDragCanvas;
return __e;
})());

__registry.set("face/index.js", (() => {
'use strict';
const __e = {};
const { Component: Component } = __mod("face/core/Component.js");
const { Observer: Observer, observe: observe, set: set, del: del, defineReactive: defineReactive } = __mod("face/core/Observer.js");
const { Compiler: Compiler } = __mod("face/core/Compiler.js");
const { Watcher: Watcher } = __mod("face/core/Watcher.js");
const { Dep: Dep } = __mod("face/core/Dep.js");
const { StyleManager: StyleManager } = __mod("face/core/StyleManager.js");
const { nextTick: nextTick } = __mod("face/core/Scheduler.js");
const { nextUid: nextUid, isObject: isObject, evalExpr: evalExpr, escapeHtml: escapeHtml } = __mod("face/core/utils.js");
__e.Component = Component;
__e.Observer = Observer;
__e.observe = observe;
__e.set = set;
__e.del = del;
__e.defineReactive = defineReactive;
__e.Compiler = Compiler;
__e.Watcher = Watcher;
__e.Dep = Dep;
__e.StyleManager = StyleManager;
__e.nextTick = nextTick;
__e.nextUid = nextUid;
__e.isObject = isObject;
__e.evalExpr = evalExpr;
__e.escapeHtml = escapeHtml;
return __e;
})());

__registry.set("face/ui/index.js", (() => {
'use strict';
const __e = {};
const { Component } = __mod("face/index.js");


const base = __mod("face/ui/base.js");
const layout = __mod("face/ui/layout.js");
const layoutAdvanced = __mod("face/ui/layout-advanced.js");
const form = __mod("face/ui/form.js");
const data = __mod("face/ui/data.js");
const feedback = __mod("face/ui/feedback.js");
const nav = __mod("face/ui/nav.js");
const other = __mod("face/ui/other.js");
const code = __mod("face/ui/code.js");
const interactive = __mod("face/ui/interactive.js");
const chat = __mod("face/ui/chat.js");
const file = __mod("face/ui/file.js");
const chart = __mod("face/ui/chart.js");
const datePicker = __mod("face/ui/date-picker.js");
const dragCanvas = __mod("face/ui/drag-canvas.js");



if (typeof window !== 'undefined') {
    window.__SimpleVueComponentCtor__ = Component;
}

const AllComponents = Object.assign(
    {},
    base, layout, layoutAdvanced, form, data, feedback, nav, other,
    code, interactive, chat, file, chart, datePicker, dragCanvas
    
);





Object.keys(AllComponents).forEach(key => {
    if (!key.startsWith('Ui')) return;
    const comp = AllComponents[key];
    const rest = key.slice(2);
    const kebab = rest.replace(/([A-Z])/g, (c, _p1, offset) => (offset ? '-' : '') + c.toLowerCase());
    Component.register('ui-' + kebab, comp);
    Component.register('ui--' + kebab, comp);
});

if (AllComponents.UiQRCode) Component.register('ui-qr-code', AllComponents.UiQRCode);
__e.base = base;
__e.layout = layout;
__e.layoutAdvanced = layoutAdvanced;
__e.form = form;
__e.data = data;
__e.feedback = feedback;
__e.nav = nav;
__e.other = other;
__e.code = code;
__e.interactive = interactive;
__e.chat = chat;
__e.file = file;
__e.chart = chart;
__e.datePicker = datePicker;
__e.dragCanvas = dragCanvas;
__e.AllComponents = AllComponents;
return __e;
})());

__registry.set("face/components/EmptyState.js", (() => {
'use strict';
const __e = {};
const EmptyState = {
    name: 'empty-state',
    props: {
        icon: { type: String, default: 'archive' },
        title: { type: String, default: '暂无数据' },
        description: { type: String, default: '' },
        size: { type: String, default: 'normal' }
    },
    template: `
        <div class="face-empty" :class="'face-empty-' + size">
            <div class="face-empty-icon"><ui-icon :name="icon" :size="48" tone="muted"></ui-icon></div>
            <div class="face-empty-title">{{ title }}</div>
            <div class="face-empty-desc" v-if="description">{{ description }}</div>
            <div class="face-empty-actions">
                <slot></slot>
            </div>
        </div>
    `,
    style: `
        .face-empty {
            display: flex;
            flex-direction: column;
            align-items: center;
            justify-content: center;
            padding: 50px 20px;
            text-align: center;
            color: var(--cs-text-muted, var(--ui-muted));
        }
        .face-empty-small { padding: 20px 12px; }
        .face-empty-large { padding: 80px 24px; }
        .face-empty-icon {
            display: flex;
            justify-content: center;
            margin-bottom: 12px;
            opacity: 0.8;
        }
        .face-empty-title {
            font-size: 15px;
            font-weight: 500;
            color: var(--cs-text-dark, var(--ui-ink));
            margin-bottom: 6px;
        }
        .face-empty-small .face-empty-title { font-size: 13px; }
        .face-empty-desc {
            font-size: 12.5px;
            color: var(--cs-text-muted, var(--ui-muted));
            line-height: 1.5;
            max-width: 420px;
            margin-bottom: 12px;
        }
        .face-empty-actions {
            margin-top: 4px;
            display: flex;
            gap: 8px;
            justify-content: center;
        }
    `
};
__e.EmptyState = EmptyState;
return __e;
})());

__registry.set("face/components/LoadingBoundary.js", (() => {
'use strict';
const __e = {};
const LoadingBoundary = {
    name: 'loading-boundary',
    props: {
        state: { type: String, default: 'loading' },
        message: { type: String, default: '' },
        detail: { type: String, default: '' },
        retryText: { type: String, default: '重试' }
    },
    methods: {
        onRetry() {
            this.$emit('retry');
        },
        onReload() {
            window.location.reload();
        }
    },
    template: `
        <div class="face-boundary">
            <div v-if="state === 'loading'" class="face-boundary-loading">
                <div class="face-boundary-spinner"></div>
                <div class="face-boundary-text">{{ message || '加载中...' }}</div>
            </div>
            <div v-else-if="state === 'error'" class="face-boundary-error">
                <div class="face-boundary-icon"><ui-icon name="x-circle" :size="48" tone="danger"></ui-icon></div>
                <div class="face-boundary-title">{{ message || '模块加载失败' }}</div>
                <div class="face-boundary-detail" v-if="detail">{{ detail }}</div>
                <div class="face-boundary-actions">
                    <button class="cs-btn primary" @click="onRetry"><ui-icon name="refresh" :size="14"></ui-icon> {{ retryText }}</button>
                    <button class="cs-btn" @click="onReload"><ui-icon name="refresh" :size="14"></ui-icon> 刷新页面</button>
                </div>
            </div>
            <div v-else class="face-boundary-ok">
                <slot></slot>
            </div>
        </div>
    `,
    style: `
        .face-boundary {
            width: 100%;
            height: 100%;
            display: flex;
            align-items: center;
            justify-content: center;
        }
        .face-boundary-ok {
            width: 100%;
            height: 100%;
        }
        .face-boundary-loading,
        .face-boundary-error {
            display: flex;
            flex-direction: column;
            align-items: center;
            justify-content: center;
            padding: 40px 20px;
            text-align: center;
            gap: 12px;
            max-width: 520px;
        }
        .face-boundary-spinner {
            width: 40px; height: 40px;
            border: 3px solid rgba(var(--ui-highlight-rgb),0.2);
            border-top-color: var(--ui-highlight);
            border-radius: 50%;
            animation: face-bd-spin 1s linear infinite;
        }
        @keyframes face-bd-spin { to { transform: rotate(360deg); } }
        .face-boundary-text {
            font-size: 14px;
            color: var(--ui-muted);
        }
        .face-boundary-icon {
            display: flex;
            justify-content: center;
        }
        .face-boundary-title {
            font-size: 17px;
            font-weight: 600;
            color: var(--ui-ink);
        }
        .face-boundary-detail {
            font-family: 'JetBrains Mono', 'Consolas', monospace;
            font-size: 12px;
            color:var(--ui-danger);
            background: var(--ui-danger-soft);
            padding: 10px 14px;
            border-radius: 8px;
            max-width: 100%;
            word-break: break-all;
            text-align: left;
            white-space: pre-wrap;
            max-height: 200px;
            overflow-y: auto;
        }
        .face-boundary-actions {
            display: flex;
            gap: 10px;
            margin-top: 6px;
            flex-wrap: wrap;
            justify-content: center;
        }
    `
};
__e.LoadingBoundary = LoadingBoundary;
return __e;
})());

__registry.set("face/components/PageShell.js", (() => {
'use strict';
const __e = {};
const PageShell = {
    name: 'page-shell',
    props: {
        title: { type: String, default: '' },
        sub: { type: String, default: '' },
        breadcrumbs: { type: Array, default: () => [] },
        fixedHeader: { type: Boolean, default: true },
        padding: { type: String, default: '0' }
    },
    methods: {
        onBreadcrumbClick(item, idx) {
            if (item.disabled || idx === this.breadcrumbs.length - 1) return;
            this.$emit('breadcrumb-click', item, idx);
        }
    },
    template: `
        <div class="face-shell">
            <header class="face-shell-head" :class="{ fixed: fixedHeader }">
                <div class="face-shell-info">
                    <div class="face-shell-title">
                        <slot name="title">
                            <h2>{{ title }}</h2>
                        </slot>
                    </div>
                    <div class="face-shell-sub" v-if="sub">{{ sub }}</div>
                    <nav class="face-shell-crumbs" v-if="breadcrumbs && breadcrumbs.length">
                        <template v-for="(bc, i) in breadcrumbs" :key="i">
                            <span class="face-crumb-item"
                                  :class="{ active: i === breadcrumbs.length - 1, clickable: i < breadcrumbs.length - 1 }"
                                  @click="onBreadcrumbClick(bc, i)">
                                {{ bc.label || bc }}
                            </span>
                            <span class="face-crumb-sep" v-if="i < breadcrumbs.length - 1">/</span>
                        </template>
                    </nav>
                </div>
                <div class="face-shell-actions">
                    <slot name="actions"></slot>
                </div>
            </header>
            <div class="face-shell-body" :style="{ padding }">
                <slot></slot>
            </div>
        </div>
    `,
    style: `
        .face-shell {
            display: flex;
            flex-direction: column;
            height: 100%;
            min-height: 0;
        }
        .face-shell-head {
            display: flex;
            justify-content: space-between;
            align-items: flex-start;
            gap: 16px;
            flex-wrap: wrap;
            padding: 16px 20px;
            background: rgba(255, 255, 255, 0.6);
            border-bottom: 1px solid rgba(var(--ui-highlight-rgb),0.15);
            border-radius: 16px 16px 0 0;
            flex-shrink: 0;
        }
        .face-shell-head.fixed {
            position: sticky;
            top: 0;
            z-index: 10;
        }
        .face-shell-info {
            flex: 1;
            min-width: 0;
        }
        .face-shell-title h2 {
            margin: 0;
            font-size: 20px;
            font-weight: 600;
            color: var(--cs-text-dark, var(--ui-heading));
            line-height: 1.3;
        }
        .face-shell-sub {
            margin-top: 4px;
            font-size: 12.5px;
            color: var(--cs-text-muted, var(--ui-muted));
        }
        .face-shell-crumbs {
            display: flex;
            align-items: center;
            gap: 4px;
            flex-wrap: wrap;
            margin-top: 8px;
            font-size: 12px;
        }
        .face-crumb-item {
            color: var(--cs-text-muted, var(--ui-muted));
            font-family: monospace;
            padding: 2px 6px;
            border-radius: 6px;
            transition: 0.15s;
        }
        .face-crumb-item.clickable {
            cursor: pointer;
            color: var(--cs-accent, var(--ui-highlight));
        }
        .face-crumb-item.clickable:hover {
            background: rgba(var(--ui-highlight-rgb),0.1);
        }
        .face-crumb-item.active {
            color: var(--cs-text-dark, var(--ui-ink));
            font-weight: 600;
        }
        .face-crumb-sep {
            color: var(--ui-border);
        }
        .face-shell-actions {
            display: flex;
            gap: 8px;
            flex-wrap: wrap;
            align-items: center;
        }
        .face-shell-body {
            flex: 1;
            min-height: 0;
            display: flex;
            flex-direction: column;
            overflow: hidden;
        }
    `
};
__e.PageShell = PageShell;
return __e;
})());

__registry.set("lib/theme.js", (() => {
'use strict';
const __e = {};
const PRESETS = [
    { id: 'mist', name: '清雾（默认）', c: { bg: '#f8fbfe', surface: '#ffffff', topbar: '#eef4fb', side: '#f3f8fd', border: '#cadcf0', accent: '#87aaeb', ink: '#1f2328', muted: '#4f5a67' } },
    { id: 'plain', name: '素白', c: { bg: '#f8fbfe', surface: '#ffffff', topbar: '#ffffff', side: '#ffffff', border: '#d8dee7', accent: '#87aaeb', ink: '#1f2328', muted: '#4f5a67' } },
    { id: 'sky', name: '天青', c: { bg: '#e9f2fc', surface: '#ffffff', topbar: '#dceaf9', side: '#eaf2fc', border: '#bfd6ef', accent: '#3f82db', ink: '#1b2733', muted: '#4c5b6b' } },
    { id: 'mint', name: '薄荷', c: { bg: '#ebf6f0', surface: '#ffffff', topbar: '#ddefe5', side: '#eef8f2', border: '#bce0cd', accent: '#2e9c72', ink: '#1c2b25', muted: '#4a5f56' } },
    { id: 'sand', name: '暖沙', c: { bg: '#faf3e6', surface: '#ffffff', topbar: '#f3e7d1', side: '#fbf5ea', border: '#e6d3b2', accent: '#b57c34', ink: '#2c2620', muted: '#6b5c49' } },
    { id: 'lilac', name: '紫雾', c: { bg: '#f3effb', surface: '#ffffff', topbar: '#e8e0f8', side: '#f6f1fd', border: '#d5c9ee', accent: '#7a5fc7', ink: '#241f33', muted: '#5d5470' } },
    { id: 'slate', name: '灰岩', c: { bg: '#eef1f5', surface: '#ffffff', topbar: '#e3e8ee', side: '#f1f4f7', border: '#ccd4de', accent: '#5a6a80', ink: '#1f242b', muted: '#4e5762' } },
    { id: 'midnight', name: '深夜（深色）', c: { bg: '#14181e', surface: '#1b2129', topbar: '#11151a', side: '#171c23', border: '#2c343e', accent: '#7fb0f0', ink: '#eef2f7', muted: '#9aa7b6' } },
    { id: 'graphite', name: '石墨（深灰）', c: { bg: '#23262b', surface: '#2b2f35', topbar: '#1e2126', side: '#262a30', border: '#3a4048', accent: '#9cc1f0', ink: '#eef1f5', muted: '#a7b0ba' } }
];

const FONTS = [
    { v: "'Inter', 'Segoe UI', 'PingFang SC', 'Microsoft YaHei', sans-serif", t: '系统默认（Inter / 苹方 / 微软雅黑）' },
    { v: "'Microsoft YaHei', 'PingFang SC', sans-serif", t: '微软雅黑' },
    { v: "'Segoe UI', system-ui, sans-serif", t: 'Segoe UI' },
    { v: "'JetBrains Mono', Consolas, monospace", t: '等宽（JetBrains Mono）' }
];

const DEFAULTS = {
    theme: 'mist',
    bg: PRESETS[0].c.bg,
    surface: PRESETS[0].c.surface,
    topbar: PRESETS[0].c.topbar,
    side: PRESETS[0].c.side,
    border: PRESETS[0].c.border,
    accent: PRESETS[0].c.accent,
    ink: PRESETS[0].c.ink,
    muted: PRESETS[0].c.muted,
    font: FONTS[0].v,
    size: 14,
    radius: 10
};

const STORAGE_KEY = 'zlite.style.v1';

const TOKENS_CSS = `
:root, [data-zl-theme="light"] {
  /* 五层结构色：原值输出，互不派生 */
  --ui-bg: #f8fbfe;
  --ui-surface: #ffffff;
  --ui-topbar: #eef4fb;
  --ui-side: #f3f8fd;
  --ui-surface-2: var(--ui-surface);
  --ui-surface-3: var(--ui-bg);
  --ui-border: #cadcf0;
  --ui-border-strong: var(--ui-border);
  --ui-heading: #14181d;
  --ui-ink: #1f2328;
  --ui-ink-2: #333d47;
  --ui-muted: #4f5a67;
  /* 高亮色：唯一出处 */
  --ui-highlight: #87aaeb;
  --ui-highlight-rgb: 135,170,235;
  --ui-icon-brand: var(--ui-highlight);
  --ui-on-brand: #0b3040;
  --ui-brand: var(--ui-bg);
  --ui-brand-strong: var(--ui-bg);
  --ui-brand-soft: var(--ui-bg);
  --ui-brand-active: var(--ui-bg);
  --ui-brand-ink: var(--ui-highlight);
  --ui-brand-line: var(--ui-highlight);
  --ui-success: #17815f;
  --ui-success-soft: #eaf6f1;
  --ui-warn: #a35f06;
  --ui-warn-soft: #fbf4e7;
  --ui-danger: #bf3b3b;
  --ui-danger-soft: #fbeeee;
  /* 字号 / 行高 / 字重 */
  --fs-2xs: 12px;
  --fs-xs: 13px;
  --fs-sm: 14px;
  --fs-base: 14px;
  --fs-md: 16px;
  --fs-lg: 20px;
  --fs-xl: 24px;
  --fs-2xl: 30px;
  --lh-tight: 1.25;
  --lh-snug: 1.4;
  --lh-base: 1.6;
  --fw-regular: 400;
  --fw-medium: 500;
  --fw-semibold: 600;
  /* 间距 / 圆角 / 字体 / 阴影 */
  --sp-1: 4px; --sp-2: 8px; --sp-3: 16px; --sp-4: 24px; --sp-5: 32px; --sp-6: 48px;
  --ui-radius-sm: 6px;
  --ui-radius: 10px;
  --ui-radius-lg: 14px;
  --ui-font: 'Inter', 'Segoe UI', 'PingFang SC', 'Microsoft YaHei', sans-serif;
  --ui-mono: 'JetBrains Mono', 'Fira Code', Consolas, monospace;
  --ui-shadow-sm: 0 1px 2px rgba(20,30,50,.04);
  --ui-shadow: 0 1px 3px rgba(20,30,50,.05), 0 8px 24px rgba(20,30,50,.05);
  --ui-shadow-lg: 0 16px 48px rgba(20,30,50,.12);
  --ui-ease: cubic-bezier(.2,.7,.3,1);
  /* 兼容旧 --zl-* / --cs-* 令牌 */
  --zl-bg: var(--ui-bg);
  --zl-surface: var(--ui-surface);
  --zl-surface-2: var(--ui-bg);
  --zl-border: var(--ui-border);
  --zl-text: var(--ui-ink);
  --zl-text-muted: var(--ui-muted);
  --zl-accent: var(--ui-highlight);
  --zl-accent-soft: rgba(var(--ui-highlight-rgb),.18);
  --zl-success: var(--ui-success);
  --zl-warning: var(--ui-warn);
  --zl-danger: var(--ui-danger);
  --zl-radius: var(--ui-radius);
  --zl-shadow: var(--ui-shadow);
  --cs-accent: var(--ui-highlight);
  --cs-text-dark: var(--ui-ink);
  --cs-text-muted: var(--ui-muted);
  --cs-bg: var(--ui-bg);
  --cs-panel: var(--ui-surface);
  --cs-border: var(--ui-border);
}
[data-zl-theme="dark"] {
  --ui-bg: #14181e;
  --ui-surface: #1b2129;
  --ui-topbar: #11151a;
  --ui-side: #171c23;
  --ui-border: #2c343e;
  --ui-highlight: #7fb0f0;
  --ui-highlight-rgb: 127,176,240;
  --ui-heading: #eef2f7;
  --ui-ink: #eef2f7;
  --ui-ink-2: #c2ccd8;
  --ui-muted: #9aa7b6;
  --ui-success: #4cc39a;
  --ui-success-soft: rgba(76,195,154,.14);
  --ui-warn: #e0a44c;
  --ui-warn-soft: rgba(224,164,76,.14);
  --ui-danger: #e06b6b;
  --ui-danger-soft: rgba(224,107,107,.14);
  --ui-shadow-sm: 0 1px 2px rgba(0,0,0,.2);
  --ui-shadow: 0 1px 3px rgba(0,0,0,.24), 0 8px 24px rgba(0,0,0,.2);
  color-scheme: dark;
}

/* ---------- 组件语义层：结构色与选中态跟随主题 ---------- */
body .zl-app, body {
  font-family: var(--ui-font);
  font-size: var(--fs-base);
  line-height: var(--lh-base);
  color: var(--ui-ink);
  -webkit-font-smoothing: antialiased;
}
body .sv-btn, .sv-btn-primary, .sv-btn-success, .sv-btn-warning, .sv-btn-danger, .sv-btn-text {
  font-family: var(--ui-font);
  font-weight: var(--fw-medium);
  font-size: var(--fs-xs);
  border-radius: var(--ui-radius-sm);
  transition: background .16s var(--ui-ease), border-color .16s var(--ui-ease), color .16s var(--ui-ease), box-shadow .16s var(--ui-ease);
}
body .sv-btn, .sv-btn-primary {
  background: var(--ui-bg);
  color: var(--ui-ink);
  border: 1px solid var(--ui-highlight);
  box-shadow: 0 1px 2px rgba(20,40,70,.06);
}
body .sv-btn:hover:not(:disabled), .sv-btn-primary:hover:not(:disabled) {
  background: var(--ui-bg);
  border-color: var(--ui-highlight);
  box-shadow: 0 0 0 2px rgba(var(--ui-highlight-rgb),.22), 0 2px 8px rgba(20,40,70,.10);
}
body .sv-btn-success { background: var(--ui-success-soft); border-color: var(--ui-success); color: var(--ui-ink); }
body .sv-btn-warning { background: var(--ui-warn-soft); border-color: var(--ui-warn); color: var(--ui-ink); }
body .sv-btn-danger  { background: var(--ui-danger-soft); border-color: var(--ui-danger); color: var(--ui-danger); }
body .sv-btn-text    { background: transparent; border-color: transparent; color: var(--ui-ink-2); }
body .sv-btn-text:hover:not(:disabled) { background: var(--ui-bg); color: var(--ui-ink); box-shadow: none; }
body .sv-btn:disabled, .sv-btn-disabled { opacity: .5; cursor: not-allowed; }

body .sv-input, .sv-textarea, .sv-select, .sv-select-trigger, .sv-date-input, .sv-input-number, .sv-chat-textarea {
  font-family: var(--ui-font);
  font-size: var(--fs-sm);
  color: var(--ui-ink);
  background: var(--ui-surface);
  border: 1px solid var(--ui-border-strong);
  border-radius: var(--ui-radius-sm);
  outline: none;
  transition: border-color .16s var(--ui-ease), box-shadow .16s var(--ui-ease);
}
body .sv-input:focus, .sv-textarea:focus, .sv-select-trigger:focus, .sv-date-input:focus, .sv-chat-textarea:focus {
  border-color: var(--ui-highlight);
  box-shadow: 0 0 0 3px rgba(var(--ui-highlight-rgb),.24);
}
body .sv-input::placeholder, .sv-textarea::placeholder, .sv-chat-textarea::placeholder { color: var(--ui-muted); }

body .sv-card, .sv-table, .sv-modal, .sv-drawer, .sv-dropdown, .sv-menu, .sv-select-dropdown,
body .sv-date-panel, .sv-file-card, .sv-dropzone, .sv-chat-box, .sv-code-box, .sv-code-block,
body .sv-empty, .sv-result, .sv-tag, .sv-ctx-menu, .sv-popconfirm, .sv-toolbar, .sv-collapse-item {
  background: var(--ui-surface);
  color: var(--ui-ink);
  border-color: var(--ui-border);
}
body .sv-card, .sv-modal, .sv-drawer, .sv-file-card, .sv-code-box, .sv-chat-box {
  border-radius: var(--ui-radius);
  box-shadow: var(--ui-shadow-sm);
}
body .sv-table th { background: var(--ui-surface-3); color: var(--ui-muted); font-weight: var(--fw-medium); font-size: var(--fs-2xs); }
body .sv-table td { border-color: var(--ui-border); }
body .sv-table tbody tr:hover td { background: var(--ui-surface-3); }

/* 组件选中态：浅底 + 高亮描边 + 近黑文字，与 code-stats-dev 完全一致 */
body .sv-btn-primary, .sv-pager-num.active, .sv-menu-item.active, .sv-tabs-tab.active,
body .sv-tree-active, .sv-dd-item.active, .sv-select-opt.active, .sv-anchor-item.active,
body .sv-step.active {
  background: var(--ui-bg);
  border-color: var(--ui-highlight);
  color: var(--ui-ink);
}
body .sv-tabs-tab.active { color: var(--ui-ink); box-shadow: inset 0 -2px 0 var(--ui-highlight); }
body .sv-menu-item.active, .sv-tree-active, .sv-pager-num.active, .sv-select-opt.active,
body .sv-dd-item.active, .sv-anchor-item.active {
  box-shadow: 0 0 0 1px rgba(var(--ui-highlight-rgb),.55);
}
body .sv-step.active .sv-step-num, .sv-switch-on .sv-switch-inner, .sv-slider-fill,
body .sv-prog-default, .sv-backtop {
  background: var(--ui-highlight);
  color: var(--ui-on-brand);
  border-color: var(--ui-highlight);
}
body .sv-slider-thumb { background: var(--ui-surface); border-color: var(--ui-highlight); }
body .sv-chat-assistant .sv-chat-avatar, .sv-chat-user .sv-chat-bubble {
  background: var(--ui-bg);
  color: var(--ui-ink);
  border: 1px solid var(--ui-highlight);
}
body .sv-avatar { background: var(--ui-bg); color: var(--ui-ink); border: 1px solid var(--ui-highlight); }
body .sv-tag-default { background: var(--ui-bg); color: var(--ui-ink); border: 1px solid var(--ui-border); }
body .sv-link, .sv-breadcrumb-item.is-link { color: var(--ui-ink); border-bottom: 1px solid var(--ui-highlight); }
body .sv-link:hover, .sv-breadcrumb-item.is-link:hover { border-bottom-color: var(--ui-border); }
body .sv-modal-mask, .sv-drawer-mask { background: rgba(20,30,50,.28); }

body input[type="checkbox"], input[type="radio"], input[type="range"], progress { accent-color: var(--ui-highlight); }
body ::selection { background: rgba(var(--ui-highlight-rgb),.38); color: var(--ui-heading); }
`;

let injected = false;

function injectTheme() {
    if (injected || typeof document === 'undefined') return;
    const el = document.createElement('style');
    el.setAttribute('data-zl-theme-css', '1');
    el.textContent = TOKENS_CSS;
    document.head.appendChild(el);
    injected = true;
    if (!document.documentElement.getAttribute('data-zl-theme')) {
        document.documentElement.setAttribute('data-zl-theme', 'light');
    }
}

function hex(v, fb) {
    const s = String(v || '').trim().replace(/^#/, '');
    if (/^[0-9a-fA-F]{6}$/.test(s)) return '#' + s.toLowerCase();
    if (/^[0-9a-fA-F]{3}$/.test(s)) return '#' + s.split('').map(c => c + c).join('').toLowerCase();
    return fb;
}

function rgbTriplet(h) {
    const m = /^#([0-9a-f]{2})([0-9a-f]{2})([0-9a-f]{2})$/i.exec(String(h));
    return m ? [parseInt(m[1], 16), parseInt(m[2], 16), parseInt(m[3], 16)].join(',') : '135,170,235';
}

function normalizeTheme(cfg = {}) {
    const out = Object.assign({}, DEFAULTS, cfg);
    ['bg', 'surface', 'topbar', 'side', 'border', 'accent', 'ink', 'muted'].forEach(k => {
        out[k] = hex(out[k], DEFAULTS[k]);
    });
    out.size = Math.max(12, Math.min(20, Number.isFinite(Number(out.size)) ? Number(out.size) : DEFAULTS.size));
    out.radius = Math.max(0, Math.min(24, Number.isFinite(Number(out.radius)) ? Number(out.radius) : DEFAULTS.radius));
    return out;
}


function applyTheme(cfg, persist = true) {
    injectTheme();
    const c = normalizeTheme(cfg);
    const root = document.documentElement;
    const set = (k, v) => root.style.setProperty(k, v);
    set('--ui-bg', c.bg);
    set('--ui-surface', c.surface);
    set('--ui-topbar', c.topbar);
    set('--ui-side', c.side);
    set('--ui-border', c.border);
    set('--ui-border-strong', c.border);
    set('--ui-highlight', c.accent);
    set('--ui-highlight-rgb', rgbTriplet(c.accent));
    set('--ui-icon-brand', c.accent);
    set('--ui-brand-ink', c.accent);
    set('--ui-brand-line', c.accent);
    set('--ui-ink', c.ink);
    set('--ui-heading', c.ink);
    set('--ui-ink-2', c.muted);
    set('--ui-muted', c.muted);
    set('--ui-font', c.font);
    set('--fs-base', c.size + 'px');
    set('--fs-sm', c.size + 'px');
    set('--ui-radius', c.radius + 'px');
    set('--ui-radius-sm', Math.max(0, c.radius - 4) + 'px');
    set('--ui-radius-lg', (c.radius + 4) + 'px');
    const rgb = rgbTriplet(c.bg).split(',').map(Number);
    const lum = (0.2126 * rgb[0] + 0.7152 * rgb[1] + 0.0722 * rgb[2]) / 255;
    root.style.colorScheme = lum < 0.5 ? 'dark' : 'light';
    root.setAttribute('data-zl-theme', lum < 0.5 ? 'dark' : 'light');
    if (persist) {
        try { localStorage.setItem(STORAGE_KEY, JSON.stringify(c)); } catch (e) {}
    }
    return c;
}

function getTheme() {
    try {
        const raw = localStorage.getItem(STORAGE_KEY);
        return normalizeTheme(raw ? JSON.parse(raw) : {});
    } catch (e) {
        return Object.assign({}, DEFAULTS);
    }
}


function setTheme(mode = 'light') {
    injectTheme();
    if (mode === 'light' || mode === 'dark') {
        const p = PRESETS.find(x => x.id === (mode === 'dark' ? 'midnight' : 'mist')) || PRESETS[0];
        return applyTheme(Object.assign({}, getTheme(), { theme: p.id }, p.c));
    }
    const p = PRESETS.find(x => x.id === mode);
    if (p) return applyTheme(Object.assign({}, getTheme(), { theme: p.id }, p.c));
    return applyTheme(Object.assign({}, getTheme(), { theme: 'custom' }));
}
__e.PRESETS = PRESETS;
__e.FONTS = FONTS;
__e.DEFAULTS = DEFAULTS;
__e.STORAGE_KEY = STORAGE_KEY;
__e.TOKENS_CSS = TOKENS_CSS;
__e.injectTheme = injectTheme;
__e.normalizeTheme = normalizeTheme;
__e.applyTheme = applyTheme;
__e.getTheme = getTheme;
__e.setTheme = setTheme;
return __e;
})());

__registry.set("lib/app.js", (() => {
'use strict';
const __e = {};
const { Component } = __mod("face/core/Component.js");
const { Compiler } = __mod("face/core/Compiler.js");
const { Watcher } = __mod("face/core/Watcher.js");
const { observe } = __mod("face/core/Observer.js");
const { evalExpr, toArray } = __mod("face/core/utils.js");
const { createRouter } = __mod("face/core/Router.js");
const { injectTheme, setTheme } = __mod("lib/theme.js");

const globalDirectives = Object.create(null);
const globalMixins = [];
const installedPlugins = new Set();
let directivePatched = false;

function parseDirectiveName(name) {
    
    const [raw, ...modifiers] = String(name).slice(2).split('.');
    return { raw, name: raw, modifiers };
}

function applyDirectives(compiler, node) {
    const vm = compiler.vm;
    if (!vm._directiveCleanups) vm._directiveCleanups = [];
    toArray(node.attributes).forEach(attr => {
        if (!attr.name.startsWith('v-')) return;
        const parsed = parseDirectiveName(attr.name);
        const def = globalDirectives[parsed.name];
        if (!def) return;
        const expr = attr.value;
        const getBinding = (value) => ({
            value,
            oldValue: undefined,
            expression: expr,
            arg: null,
            modifiers: parsed.modifiers,
        });
        const binding = getBinding(expr ? evalExpr(expr, vm) : undefined);
        const ctx = {
            el: node,
            binding,
            vm,
            modifiers: parsed.modifiers,
            expression: expr,
        };
        try { if (typeof def.bind === 'function') def.bind(node, binding, ctx); }
        catch (e) { console.error('[Zlite] directive bind:', parsed.name, e); }

        if (expr) {
            const w = new Watcher(vm, expr, (nv, ov) => {
                binding.oldValue = ov;
                binding.value = nv;
                try { if (typeof def.update === 'function') def.update(node, binding, ctx); }
                catch (e) { console.error('[Zlite] directive update:', parsed.name, e); }
            });
            vm._directiveCleanups.push(() => w.teardown());
        }
        vm._directiveCleanups.push(() => {
            try { if (typeof def.unbind === 'function') def.unbind(node, binding, ctx); }
            catch (e) { console.error('[Zlite] directive unbind:', parsed.name, e); }
        });
    });
}

function patchCompilerForDirectives() {
    if (directivePatched) return;
    directivePatched = true;
    const base = Compiler.prototype.compileElement;
    Compiler.prototype.compileElement = function (node) {
        if (node.nodeType === 1 && Object.keys(globalDirectives).length) {
            applyDirectives(this, node);
        }
        return base.call(this, node);
    };
    const baseDestroy = Component.prototype.$destroy;
    Component.prototype.$destroy = function () {
        (this._directiveCleanups || []).forEach(fn => fn());
        this._directiveCleanups = [];
        return baseDestroy.call(this);
    };
}

function mergeOptions(target, mixin) {
    if (!mixin) return target;
    const out = Object.assign({}, target);
    out.data = function () {
        const a = typeof target.data === 'function' ? target.data.call(this) : (target.data || {});
        const b = typeof mixin.data === 'function' ? mixin.data.call(this) : (mixin.data || {});
        return Object.assign(b, a); 
    };
    out.methods = Object.assign({}, mixin.methods || {}, target.methods || {});
    out.computed = Object.assign({}, mixin.computed || {}, target.computed || {});
    out.watch = Object.assign({}, mixin.watch || {}, target.watch || {});
    ['created', 'beforeMount', 'mounted', 'beforeDestroy', 'destroyed'].forEach(hook => {
        const fns = [mixin[hook], target[hook]].filter(f => typeof f === 'function');
        if (fns.length) out[hook] = function (...args) { fns.forEach(f => f.apply(this, args)); };
    });
    return out;
}

function mixin(obj) {
    if (obj && typeof obj === 'object') globalMixins.push(obj);
    return api;
}

function directive(name, def) {
    if (!name || !def) return api;
    globalDirectives[String(name).replace(/^v-/, '')] = def;
    patchCompilerForDirectives();
    return api;
}

function register(name, def) {
    return Component.register(name, def);
}

function defineComponent(options) {
    return options;
}

function use(plugin, ...args) {
    if (typeof plugin === 'function') {
        if (!installedPlugins.has(plugin)) {
            installedPlugins.add(plugin);
            plugin(api, ...args);
        }
    } else if (plugin && typeof plugin.install === 'function') {
        if (!installedPlugins.has(plugin)) {
            installedPlugins.add(plugin);
            plugin.install(api, ...args);
        }
    }
    return api;
}











function createStore(options = {}) {
    const state = options.state || {};
    observe(state);
    const getters = Object.create(null);
    const mutations = options.mutations || {};
    const actions = options.actions || {};
    const subs = [];

    Object.keys(options.getters || {}).forEach(key => {
        const fn = options.getters[key];
        const w = new Watcher(state, () => fn.call(state, state), () => {}, { lazy: true });
        Object.defineProperty(getters, key, {
            enumerable: true,
            get() { if (w.dirty) w.evaluate(); return w.value; }
        });
    });

    return {
        state,
        getters,
        commit(type, payload) {
            const fn = mutations[type];
            if (typeof fn !== 'function') {
                if (typeof console !== 'undefined') console.warn('[Zlite] unknown mutation:', type);
                return;
            }
            fn.call(state, state, payload);
            const info = { type, payload };
            subs.forEach(s => s(state, info));
        },
        async dispatch(type, payload) {
            const fn = actions[type];
            if (typeof fn !== 'function') {
                if (typeof console !== 'undefined') console.warn('[Zlite] unknown action:', type);
                return;
            }
            return fn({ state, getters, commit: this.commit.bind(this), dispatch: this.dispatch.bind(this) }, payload);
        },
        subscribe(fn) {
            subs.push(fn);
            return () => { const i = subs.indexOf(fn); if (i >= 0) subs.splice(i, 1); };
        }
    };
}


function createApp(options = {}) {
    injectTheme();
    let rootOptions = Object.assign({}, options);

    
    function buildOptions(local) {
        let merged = Object.assign({}, local);
        globalMixins.forEach(m => { merged = mergeOptions(merged, m); });
        return mergeOptions(merged, rootOptions.mixin || null);
    }

    const app = {
        version: '1.0.0',
        $options: options,
        $store: options.store || null,
        $router: options.router || null,
        use,
        mixin,
        directive,
        register,
        component: register,
        setTheme,
        createStore,
        defineComponent,
        
        createComponent(localOptions) {
            const Ctor = Component;
            return new Ctor(buildOptions(localOptions));
        },
        
        mount(target) {
            const host = typeof target === 'string' ? document.querySelector(target) : target;
            if (!host) throw new Error('[Zlite] mount target not found: ' + target);
            
            const opts = buildOptions(rootOptions);
            const origCreated = opts.created;
            opts.created = function () {
                if (app.$store) this.$store = app.$store;
                if (app.$router) this.$router = app.$router;
                if (typeof origCreated === 'function') origCreated.call(this);
            };
            if (app.$router && typeof app.$router.start === 'function') {
                const start = app.$router.start.bind(app.$router);
                const prevMounted = opts.mounted;
                opts.mounted = function () {
                    if (typeof prevMounted === 'function') prevMounted.call(this);
                    start();
                };
            }
            const root = new Component(opts);
            root.$app = app;
            root.$mount = () => root.mount(host);
            return root.mount(host);
        }
    };

    
    if (options.plugins) options.plugins.forEach(p => use(p));
    return app;
}

const api = {
    createApp,
    use,
    mixin,
    directive,
    register,
    defineComponent,
    createStore,
    createRouter,
    injectTheme,
    setTheme,
};
__e.mixin = mixin;
__e.directive = directive;
__e.register = register;
__e.defineComponent = defineComponent;
__e.use = use;
__e.createStore = createStore;
__e.createApp = createApp;
return __e;
})());

__registry.set("lib/index.js", (() => {
'use strict';
const __e = {};
const { Component } = __mod("face/core/Component.js");
const { Observer, observe, defineReactive, set, del } = __mod("face/core/Observer.js");
const { Compiler } = __mod("face/core/Compiler.js");
const { Watcher } = __mod("face/core/Watcher.js");
const { Dep } = __mod("face/core/Dep.js");
const { StyleManager } = __mod("face/core/StyleManager.js");
const { nextTick } = __mod("face/core/Scheduler.js");
const { Router, createRouter } = __mod("face/core/Router.js");
const { VNode, createVNode, createTextVNode, createEmptyVNode } = __mod("face/core/VNode.js");
const { createElm, patchVnode, patch } = __mod("face/core/Patch.js");
const coreUtils = __mod("face/core/utils.js");
const { registerIconCatalog, resolveIcon, iconNames, iconTones, hasIcon } = __mod("face/core/icons.js");
const { TONES: ICON_TONES, ALIASES: ICON_ALIASES, EMOJI_MAP, ICONS, ICON_NAMES } = __mod("lib/icons.js");

const sharedIndex = __mod("face/shared/index.js");
const sharedCompile = __mod("face/shared/compile.js");
const sharedDownload = __mod("face/shared/download.js");
const sharedFile = __mod("face/shared/file.js");
const sharedHttp = __mod("face/shared/http.js");
const sharedMessage = __mod("face/shared/message.js");
const sharedMisc = __mod("face/shared/misc.js");

const utilsIndex = __mod("face/utils/index.js");
const utilsBus = __mod("face/utils/bus.js");
const utilsDownload = __mod("face/utils/download.js");
const utilsHttp = __mod("face/utils/http.js");

const uiBase = __mod("face/ui/base.js");
const uiLayout = __mod("face/ui/layout.js");
const uiLayoutAdvanced = __mod("face/ui/layout-advanced.js");
const uiForm = __mod("face/ui/form.js");
const uiData = __mod("face/ui/data.js");
const uiFeedback = __mod("face/ui/feedback.js");
const uiNav = __mod("face/ui/nav.js");
const uiOther = __mod("face/ui/other.js");
const uiCode = __mod("face/ui/code.js");
const uiInteractive = __mod("face/ui/interactive.js");
const uiChat = __mod("face/ui/chat.js");
const uiFile = __mod("face/ui/file.js");
const uiChart = __mod("face/ui/chart.js");
const uiDatePicker = __mod("face/ui/date-picker.js");
const uiDragCanvas = __mod("face/ui/drag-canvas.js");
const { AllComponents } = __mod("face/ui/index.js");

const { EmptyState } = __mod("face/components/EmptyState.js");
const { LoadingBoundary } = __mod("face/components/LoadingBoundary.js");
const { PageShell } = __mod("face/components/PageShell.js");

const appApi = __mod("lib/app.js");
const themeApi = __mod("lib/theme.js");

const VERSION = '1.0.0';


registerIconCatalog({ tones: ICON_TONES, icons: ICONS, emojiMap: EMOJI_MAP, aliases: ICON_ALIASES });


Component.register('page-shell', PageShell);
Component.register('empty-state', EmptyState);
Component.register('loading-boundary', LoadingBoundary);

const ui = {
    base: uiBase, layout: uiLayout, layoutAdvanced: uiLayoutAdvanced,
    form: uiForm, data: uiData, feedback: uiFeedback, nav: uiNav,
    other: uiOther, code: uiCode, interactive: uiInteractive,
    chat: uiChat, file: uiFile, chart: uiChart,
    datePicker: uiDatePicker, dragCanvas: uiDragCanvas,
};

const components = Object.freeze(Object.assign(
    {},
    AllComponents,
    { EmptyState, LoadingBoundary, PageShell }
));

const componentTags = Object.freeze(
    Object.keys(Component.globalComponents).sort()
);

const Zlite = {
    version: VERSION,
    
    createApp: appApi.createApp,
    use: appApi.use,
    mixin: appApi.mixin,
    directive: appApi.directive,
    register: Component.register,
    defineComponent: appApi.defineComponent,
    createStore: appApi.createStore,
    createRouter,
    injectTheme: themeApi.injectTheme,
    setTheme: themeApi.setTheme,
    getTheme: themeApi.getTheme,
    applyTheme: themeApi.applyTheme,
    normalizeTheme: themeApi.normalizeTheme,
    THEME_PRESETS: themeApi.PRESETS,
    THEME_DEFAULTS: themeApi.DEFAULTS,
    THEME_FONTS: themeApi.FONTS,
    TOKENS_CSS: themeApi.TOKENS_CSS,
    
    Component, Observer, observe, defineReactive, set, del,
    Compiler, Watcher, Dep, StyleManager, nextTick,
    Router, VNode, createVNode, createTextVNode, createEmptyVNode,
    createElm, patchVnode, patch,
    
    components, componentTags, ui,
    icons: Object.freeze({
        names: ICON_NAMES,
        tones: ICON_TONES,
        aliases: ICON_ALIASES,
        emojiMap: EMOJI_MAP,
        map: ICONS,
        resolve: resolveIcon,
        has: hasIcon,
        list: iconNames,
        palette: iconTones,
        register: registerIconCatalog,
    }),
    shared: sharedIndex,
    utils: utilsIndex,
    bus: utilsBus.bus,
    http: sharedHttp,
    download: sharedDownload,
    message: sharedMessage,
    misc: sharedMisc,
    compile: sharedCompile,
    coreUtils,
    
    toast: sharedMessage.toast,
    Message: sharedMessage.Message,
    Notification: sharedMessage.Notification,
    debounce: sharedMisc.debounce,
    throttle: sharedMisc.throttle,
    escapeHtml: sharedMisc.escapeHtml,
    uid: sharedMisc.uid,
    $: utilsIndex.$,
    $$: utilsIndex.$$,
    ready: utilsIndex.ready,
};


if (typeof document !== 'undefined') themeApi.injectTheme();
__e.VERSION = VERSION;
__e.ui = ui;
__e.components = components;
__e.componentTags = componentTags;
__e.Zlite = Zlite;
__e.default = Zlite; __e.Zlite = Zlite;
return __e;
})());
return __mod("lib/index.js");
})()
return __exports.default});
