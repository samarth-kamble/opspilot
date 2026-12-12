import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createStore } from 'zustand/vanilla';
import { SessionManager, SAFETY_KEY } from '@/lib/auth/session-manager';
import { initialAuthState, sessionState } from '@/stores/auth-store';
import { ApiError } from '@/lib/api/errors';
import { bindAuthCache } from '@/lib/auth/query-cache';
import { QueryClient } from '@tanstack/react-query';

const delay = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
function response(user = crypto.randomUUID(), extra = {}, number = 1) {
  const token = [Buffer.from('{"alg":"RS256"}').toString('base64url'), Buffer.from(JSON.stringify({ sub: user, exp: Math.floor(Date.now()/1000)+900, sid: crypto.randomUUID(), ...extra, jti: `${number}` })).toString('base64url'), 'synthetic-signature'].join('.');
  return { accessToken: token, tokenType: 'Bearer', expiresIn: 900, user: { id: user, name: 'Test', email: 'person@example.test', emailVerified: false } };
}
function environment(transport, capabilities = {}, hasSession = true) {
  const values = new Map(), peers = [], managers = [];
  if (hasSession) values.set(SAFETY_KEY, JSON.stringify({ status: 'ready', id: crypto.randomUUID() }));
  let queue = Promise.resolve();
  const lock = (run) => { const task = queue.then(run, run); queue = task.catch(() => {}); return task; };
  function tab() {
    const entry = { messages: [], storageListener: null };
    peers.push(entry);
    const store = createStore(() => ({ ...initialAuthState }));
    const storage = {
      getItem: (key) => values.get(key) ?? null,
      setItem: (key, value) => {
        assert(!value.includes('accessToken') && !value.includes('example.test'), 'Safety metadata must not contain credentials or personal data');
        values.set(key,value);
        for (const peer of peers) if (peer !== entry) queueMicrotask(() => peer.storageListener?.());
      },
    };
    const channel = {
      addEventListener: (_type, listener) => entry.messages.push(listener),
      postMessage: (data) => { for (const peer of peers) if (peer !== entry) queueMicrotask(() => peer.messages.forEach((listener) => listener({ data: structuredClone(data) }))); },
      close: () => { entry.messages = []; },
    };
    const manager = new SessionManager(store, transport, {
      storage: capabilities.storage === false ? null : storage,
      channel: capabilities.channel === false ? null : channel,
      lock: capabilities.lock === false ? null : lock, peerWaitMs: 5,
      listenStorage: (listener) => { entry.storageListener = listener; return () => { entry.storageListener = null; }; },
    });
    managers.push(manager); return { manager, store };
  }
  return { tab, values, close: () => managers.forEach((manager) => manager.dispose()) };
}
const noLogout = async () => {};

test('a fresh browser stays signed out without calling refresh', async () => {
  let calls = 0;
  const env = environment({ refresh: async () => { calls++; return response(); }, logout: noLogout }, {}, false);
  const { manager, store } = env.tab();
  await manager.restore();
  assert.equal(calls, 0);
  assert.equal(store.getState().status, 'anonymous');
  assert.equal(store.getState().error, null);
  env.close();
});

test('a rejected cookie during bootstrap leaves all tabs signed out without retrying', async () => {
  let calls = 0;
  const env = environment({
    refresh: async () => { calls++; throw new ApiError('Please log in.', 401); },
    logout: noLogout,
  });
  const first = env.tab();
  const second = env.tab();
  await Promise.all([first.manager.restore(), first.manager.restore(), second.manager.restore()]);
  await first.manager.restore();
  for (const { store } of [first, second]) {
    assert.equal(store.getState().status, 'anonymous');
    assert.equal(store.getState().error, null);
  }
  assert.equal(calls, 1);
  env.close();
});

test('activation publishes the new tenant across tabs without rotating cookies', async () => {
  const userId = crypto.randomUUID(), sid = crypto.randomUUID(), organization = crypto.randomUUID();
  let rotations = 0;
  const env = environment({
    refresh: async () => { rotations++; return response(userId,{sid}); },
    logout: noLogout,
  });
  const first = env.tab(), second = env.tab();
  await first.manager.restore();
  await second.manager.restore();
  await first.manager.activateOrganization(organization, async () => response(userId,{sid,org_id:organization,role:'OWNER'}));
  await delay(5);
  for (const {store} of [first,second]) {
    assert.deepEqual(store.getState().organization,{id:organization,role:'OWNER'});
  }
  assert.equal(rotations,1);
  env.close();
});

test('ambiguous activation reconciles with refresh without replaying activation', async () => {
  const userId = crypto.randomUUID(), sid = crypto.randomUUID(), organization = crypto.randomUUID();
  let activationCalls = 0, rotations = 0;
  const env = environment({
    refresh: async () => {
      rotations++;
      return response(userId, activationCalls ? {sid,org_id:organization,role:'OWNER'} : {sid});
    },
    logout: noLogout,
  });
  const {manager,store} = env.tab();
  await manager.restore();
  await assert.rejects(manager.activateOrganization(organization, async () => {
    activationCalls++;
    throw new ApiError('Connection lost');
  }));
  assert.equal(activationCalls,1);
  assert.equal(rotations,2);
  assert.deepEqual(store.getState().organization,{id:organization,role:'OWNER'});
  env.close();
});

test('logout supersedes an activation response already on its way back', async () => {
  const userId = crypto.randomUUID(), sid = crypto.randomUUID(), organization = crypto.randomUUID();
  const env = environment({ refresh: async () => response(userId,{sid}), logout:noLogout });
  const {manager,store} = env.tab();
  await manager.restore();
  let started, resume;
  const reachedServer = new Promise((resolve) => { started = resolve; });
  const responsePending = new Promise((resolve) => { resume = resolve; });
  const activation = manager.activateOrganization(organization, async () => {
    started();
    await responsePending;
    return response(userId,{sid,org_id:organization,role:'OWNER'});
  });
  await reachedServer;
  const logout = manager.logout();
  resume();
  await assert.rejects(activation,{status:409});
  await logout;
  assert.equal(store.getState().status,'anonymous');
  assert.equal(store.getState().organization,null);
  env.close();
});

test('temporary bootstrap failure stays distinct from sign-out and is not retried', async () => {
  let calls = 0;
  const env = environment({
    refresh: async () => { calls++; throw new ApiError('Connection lost'); },
    logout: noLogout,
  });
  const { manager, store } = env.tab();
  await assert.rejects(manager.restore(), { status: 0 });
  await manager.restore();
  assert.equal(calls, 1);
  assert.equal(store.getState().status, 'unavailable');
  assert.equal(store.getState().error, 'Connection lost');
  await manager.authenticate(async () => response());
  assert.equal(store.getState().status, 'authenticated');
  assert.equal(store.getState().error, null);
  env.close();
});

test('single-flight restoration rotates once within a tab', async () => {
  let calls = 0; const body = response();
  const env = environment({ refresh: async () => { calls++; await delay(10); return body; }, logout: noLogout });
  const { manager, store } = env.tab();
  await Promise.all(Array.from({length: 12}, () => manager.refresh()));
  assert.equal(calls,1); assert.equal(store.getState().status,'authenticated'); env.close();
});
test('concurrent tabs recheck peers inside the shared lock and rotate once', async () => {
  let calls = 0; const body = response();
  const env = environment({ refresh: async () => { calls++; await delay(10); return body; }, logout: noLogout });
  const tabs = Array.from({length: 5}, () => env.tab());
  await Promise.all(tabs.map(({manager}) => manager.refresh()));
  assert.equal(calls,1); for (const {store} of tabs) assert.equal(store.getState().accessToken,body.accessToken);
  const fresh = env.tab(); await fresh.manager.refresh(); assert.equal(calls,1); env.close();
});
test('after one tab refreshes, a waiting tab reuses the new credential', async () => {
  const user = crypto.randomUUID(); let calls = 0;
  const env = environment({ refresh: async () => response(user, {}, ++calls), logout: noLogout });
  const a = env.tab(), b = env.tab(); const first = await a.manager.refresh(); await b.manager.refresh();
  await Promise.all([a.manager.refresh(first.response.accessToken), b.manager.refresh(first.response.accessToken)]);
  assert.equal(calls,2); assert.equal(a.store.getState().accessToken,b.store.getState().accessToken); env.close();
});
test('definitive refresh rejection clears memory and propagates logout', async () => {
  let reject = false;
  const env = environment({ refresh: async () => { if (reject) throw new ApiError('Please log in.',401); return response(); }, logout: noLogout });
  const a = env.tab(), b = env.tab(); const first = await a.manager.refresh(); await b.manager.refresh(); reject = true;
  await assert.rejects(a.manager.refresh(first.response.accessToken)); await delay(5);
  for (const {store} of [a,b]) { assert.equal(store.getState().status,'anonymous'); assert.equal(store.getState().accessToken,null); }
  env.close();
});
test('uncertain rotation preserves user data but blocks further rotations, including new tabs', async () => {
  let calls = 0, fail = false;
  const env = environment({ refresh: async () => { calls++; if (fail) throw new ApiError('Unavailable',0); return response(); }, logout: noLogout });
  const a = env.tab(); const first = await a.manager.refresh(); fail = true;
  await assert.rejects(a.manager.refresh(first.response.accessToken));
  assert.equal(a.store.getState().status,'unavailable'); assert.notEqual(a.store.getState().user,null);
  await assert.rejects(a.manager.refresh()); const b = env.tab(); await assert.rejects(b.manager.refresh()); assert.equal(calls,2); env.close();
});
test('abandoned rotation marker fails closed after a tab crash', async () => {
  let calls = 0; const env = environment({ refresh: async () => { calls++; return response(); }, logout: noLogout });
  env.values.set(SAFETY_KEY, JSON.stringify({ status:'refreshing', id:crypto.randomUUID() }));
  await assert.rejects(env.tab().manager.refresh()); assert.equal(calls,0); env.close();
});
test('unsupported browser coordination never rotates automatically', async () => {
  for (const capabilities of [{ lock:false }, { channel:false }, { storage:false }]) {
    let calls = 0; const env = environment({ refresh: async () => { calls++; return response(); }, logout: noLogout },capabilities);
    const {manager,store} = env.tab(); await assert.rejects(manager.refresh()); assert.equal(calls,0); assert.equal(store.getState().status,'unavailable'); env.close();
  }
});
test('fresh explicit sign-in recovers safely from an uncertain response', async () => {
  const env = environment({ refresh: async () => { throw new ApiError('Unavailable'); }, logout: noLogout });
  const {manager,store} = env.tab(); await assert.rejects(manager.refresh()); await manager.authenticate(async () => response());
  assert.equal(store.getState().status,'authenticated'); assert.equal(JSON.parse(env.values.get(SAFETY_KEY)).status,'ready'); env.close();
});
test('logout fences an in-flight refresh and cannot resurrect it', async () => {
  let release; let started;
  const begun = new Promise((resolve) => { started = resolve; });
  const wait = new Promise((resolve) => { release = resolve; });
  let loggedOut = 0;
  const env = environment({ refresh: async () => { started(); await wait; return response(); }, logout: async () => { loggedOut++; } });
  const {manager,store} = env.tab(); const refresh = manager.refresh(); await begun;
  const logout = manager.logout(); release(); await assert.rejects(refresh); await logout;
  assert.equal(loggedOut,1); assert.equal(store.getState().status,'anonymous'); assert.equal(store.getState().accessToken,null); env.close();
});
test('logout is serialized, clears peers and remains signed out after a reload', async () => {
  const env = environment({ refresh: async () => response(), logout: noLogout });
  const a = env.tab(), b = env.tab(); await a.manager.refresh(); await b.manager.refresh(); await a.manager.logout(); await delay(5);
  assert.equal(b.store.getState().user,null); const c = env.tab(); await assert.rejects(c.manager.refresh()); assert.equal(c.store.getState().status,'anonymous'); env.close();
});
test('lost logout response does not silently restore the session', async () => {
  const env = environment({ refresh: async () => response(), logout: async () => { throw new ApiError('Unavailable'); } });
  const a = env.tab(); await a.manager.refresh(); await assert.rejects(a.manager.logout());
  assert.equal(a.store.getState().user,null);
  assert.equal(a.store.getState().status,'anonymous');
  assert.equal(a.store.getState().error,null);
  const b = env.tab(); await b.manager.restore(); assert.equal(b.store.getState().status,'anonymous'); env.close();
});
test('malformed authentication response cannot create an authenticated state', async () => {
  const env = environment({ refresh: async () => ({accessToken:'bad'}), logout:noLogout });
  const {manager,store} = env.tab(); await assert.rejects(manager.refresh()); assert.notEqual(store.getState().status,'authenticated'); env.close();
});
test('private caches clear on account, tenant, role and logout changes', () => {
  const store = createStore(() => ({...initialAuthState})); const cache = new QueryClient(); const stop = bindAuthCache(store,cache);
  const user = response(); store.setState(sessionState({ response:user, expiresAt:Date.now()+900000 }));
  for (const update of [{organization:{id:crypto.randomUUID(),role:'OWNER'}}, {organization:{id:crypto.randomUUID(),role:'ADMIN'}}, {user:response().user}, {...initialAuthState,status:'anonymous'}]) {
    cache.setQueryData(['private','test'],{secret:'private fixture'}); store.setState(update); assert.equal(cache.getQueryData(['private','test']),undefined);
  }
  stop(); cache.clear();
});

test('a lock acquisition failure leaves an actionable unavailable state', async () => {
  const store=createStore(()=>({...initialAuthState}));
  const manager=new SessionManager(store,{refresh:async()=>{throw Error('must not run')},logout:noLogout},{storage:{getItem:()=>null,setItem:()=>{}},channel:null,lock:async()=>{throw new Error('lock timed out')}});
  await assert.rejects(manager.refresh());assert.equal(store.getState().status,'unavailable');manager.dispose();
});

test('unsupported coordination still permits explicit sign-in, never automatic rotation', async () => {
  for (const capability of [{lock:false},{channel:false}]) {
    let rotations=0; const env=environment({refresh:async()=>{rotations++;return response()},logout:noLogout},capability);
    const {manager,store}=env.tab(); const signedIn=await manager.authenticate(async()=>response());
    assert.equal(await manager.token(),signedIn.response.accessToken);
    await assert.rejects(manager.refresh(signedIn.response.accessToken));assert.equal(rotations,0);
    await manager.logout();assert.equal(store.getState().user,null);env.close();
  }
});
