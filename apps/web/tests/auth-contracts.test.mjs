import { test, after } from 'node:test';
import assert from 'node:assert/strict';
import { AxiosError } from 'axios';
import { publicApi } from '@/lib/api/http';
import { api } from '@/lib/api/client';
import { getSessionManager } from '@/lib/auth/session';
import { authScope, useAuthStore } from '@/stores/auth-store';
import { toApiError } from '@/lib/api/errors';
import * as auth from '@/features/auth/api/auth-api';
import { loginSchema, registerSchema, newPasswordSchema } from '@/features/auth/schemas/auth';
import { createFragmentStore } from '@/lib/auth/fragment';
import { afterSignIn, safeDestination } from '@/lib/auth/navigation';
import { clearPendingInvitation, getPendingInvitation, savePendingInvitation } from '@/lib/auth/pending-invitation';
import { activateOrganization, createOrganization, listOrganizations } from '@/features/organizations/api/organizations';
import { acceptInvitation, rejectInvitation } from '@/features/invitations/api/invitations';
import { activeWorkspace, workspacePath } from '@/features/organizations/workspace-route';
import { canManageMember, managedRoles } from '@/features/organizations/components/settings/permissions';
import * as management from '@/features/organizations/api/management';
import * as sessions from '@/features/account/api/sessions';
import * as connections from '@/features/account/api/connections';
import { completeConnectionFlow, hasConnectionProof, takeConnectionProof } from '@/features/account/oauth-flow';
import { workspaceManagementOptions } from '@/features/organizations/hooks/use-management';
import { QueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';

const values = new Map(); const events = new EventTarget();
const tabValues = new Map();
globalThis.window = { localStorage:{getItem:key=>values.get(key)??null,setItem:(key,value)=>values.set(key,value)},
  location:{search:''},sessionStorage:{getItem:key=>tabValues.get(key)??null,setItem:(key,value)=>tabValues.set(key,value),removeItem:key=>tabValues.delete(key)},
  addEventListener:events.addEventListener.bind(events),removeEventListener:events.removeEventListener.bind(events) };
let queue = Promise.resolve();
Object.defineProperty(globalThis, 'navigator', { configurable:true,value:{locks:{request:(_name,_options,run)=>{const task=queue.then(run,run);queue=task.catch(()=>{});return task;}}} });
let version=0;
const user={id:crypto.randomUUID(),name:'Person',email:'person@example.test',emailVerified:false};
const sid = crypto.randomUUID();
function body(lifetime=900, claims={}){return {user,tokenType:'Bearer',expiresIn:lifetime,accessToken:[Buffer.from('{}').toString('base64url'),Buffer.from(JSON.stringify({sub:user.id,sid,exp:Math.floor(Date.now()/1000)+lifetime,jti:String(++version),...claims})).toString('base64url'),'synthetic'].join('.')};}
let respond = () => ({status:204,data:undefined});
const requests=[];
async function adapter(config){
  assert.equal(config.withCredentials,true);assert(!config.headers.has('Origin'));assert(!config.headers.has('Cookie'));
  assert(config.headers.get('X-Correlation-ID'));
  requests.push({url:config.url,method:config.method,authorization:config.headers.get('Authorization'),csrf:config.headers.get('X-OpsPilot-CSRF'),body:config.data?JSON.parse(config.data):undefined,params:config.params});
  const result=await respond(config,requests.at(-1));
  const response={...result,headers:result.headers||{},config,statusText:'fixture'};
  if(result.status>=400)throw new AxiosError('fixture','ERR_BAD_RESPONSE',config,{},response);
  return response;
}
publicApi.defaults.adapter=adapter;api.defaults.adapter=adapter;
after(()=>getSessionManager().dispose());
function setup(fn){requests.length=0;respond=fn;}
async function signedIn(lifetime=900){respond=()=>({status:200,data:body(lifetime)});await auth.login({email:user.email,password:'valid password for test'});requests.length=0;}

test('registration sends the actual request and returns only the user contract',async()=>{
  setup((_config,request)=>{assert.deepEqual(Object.keys(request.body).sort(),['email','name','password']);return{status:201,data:user}});
  const result=await auth.register({name:user.name,email:user.email,password:'a long test password'});
  assert.deepEqual(result,user);assert.equal(requests[0].url,'/api/v1/auth/register');assert(!requests[0].authorization);
});
test('login establishes an in-memory session using the actual response',async()=>{
  await signedIn();assert.equal(useAuthStore.getState().user.id,user.id);assert.equal(useAuthStore.getState().status,'authenticated');
  for(const value of values.values())assert(!value.includes('accessToken')&&!value.includes(user.id));
});
test('verification, resend and recovery use their exact public contracts',async()=>{
  setup(()=>({status:204}));const token='v'.repeat(43);
  await auth.verifyEmail(token);await auth.resendVerification({email:user.email});await auth.forgotPassword({email:user.email});await auth.resetPassword({token,newPassword:'a long replacement password'});
  assert.deepEqual(requests.map(r=>r.url),['/api/v1/auth/verify-email','/api/v1/auth/resend-verification','/api/v1/auth/forgot-password','/api/v1/auth/reset-password']);
  assert.deepEqual(requests[0].body,{token});assert.deepEqual(Object.keys(requests[3].body).sort(),['newPassword','token']);
  assert(requests.every(r=>!r.authorization));assert.equal(useAuthStore.getState().user,null);
});
test('GET retries once after one refresh and forwards the new Bearer',async()=>{
  await signedIn();let gets=0,refreshes=0;
  respond=(config)=>{if(config.url.endsWith('/refresh')){refreshes++;return{status:200,data:body()}}gets++;return gets===1?{status:401,data:{status:401}}:{status:200,data:[]}};
  await api.get('/api/v1/auth/sessions');assert.equal(gets,2);assert.equal(refreshes,1);
  assert.notEqual(requests[0].authorization,requests.at(-1).authorization);
  assert.equal(requests.find(r=>r.url.endsWith('/refresh')).csrf,'1');
});
test('a rejected non-idempotent request is never automatically replayed',async()=>{
  await signedIn();let writes=0;
  respond=(config)=>config.url.endsWith('/refresh')?{status:200,data:body()}:(writes++,{status:401,data:{status:401}});
  await assert.rejects(api.post('/api/v1/organizations',{name:'Test'}));assert.equal(writes,1);
});
test('near-expired credentials refresh before a mutation is sent',async()=>{
  await signedIn(10);respond=(config)=>config.url.endsWith('/refresh')?{status:200,data:body()}:{status:201,data:{}};
  await api.post('/api/v1/organizations',{name:'Test'});
  assert.deepEqual(requests.map(r=>r.url),['/api/v1/auth/refresh','/api/v1/organizations']);
});
test('a second 401 stops the retry loop and invalidates the session',async()=>{
  await signedIn();let gets=0,refreshes=0;
  respond=(config)=>config.url.endsWith('/refresh')?(refreshes++,{status:200,data:body()}):(gets++,{status:401,data:{status:401}});
  await assert.rejects(api.get('/api/v1/auth/sessions'));assert.equal(refreshes,1);assert.equal(gets,2);assert.equal(useAuthStore.getState().status,'anonymous');
});
test('OAuth exchange is single-use, deduplicated and cookie protected',async()=>{
  setup(()=>({status:200,data:body()}));const code='c'.repeat(43);
  await Promise.all([auth.exchangeOAuth(code),auth.exchangeOAuth(code)]);
  assert.equal(requests.length,1);assert.deepEqual(requests[0].body,{code});assert.equal(requests[0].csrf,'1');
  await assert.rejects(auth.exchangeOAuth(code));assert.equal(requests.length,1);
});
test('logout uses cookie protection without Bearer authentication',async()=>{
  setup(()=>({status:204}));await getSessionManager().logout();
  assert.equal(requests[0].url,'/api/v1/auth/logout');assert.equal(requests[0].csrf,'1');assert(!requests[0].authorization);assert.equal(useAuthStore.getState().accessToken,null);
});
test('public credential failures do not invoke the refresh interceptor',async()=>{
  setup(()=>({status:401,data:{detail:'internal secret detail'}}));
  let problem;try{await auth.login({email:user.email,password:'private password'})}catch(e){problem=e}
  assert.equal(problem.message,'Email or password is incorrect.');assert.equal(requests.length,1);assert(!JSON.stringify(problem).includes('private password'));assert(!problem.config);
});
test('ProblemDetail fields, rate limits and service failures map to safe copy',async()=>{
  setup(()=>({status:400,data:{type:'about:blank',status:400,detail:'UTF-8 BCrypt details',errors:[{field:'password',message:'internal limit',rejectedValue:'do not echo'}]}}));
  try{await publicApi.post('/api/v1/auth/register',{})}catch(error){assert.equal(error.fields.password,'Choose a different password.');assert(!JSON.stringify(error).includes('do not echo'));assert(!error.message.includes('BCrypt'))}
  respond=()=>({status:429,headers:{'retry-after':'30','x-correlation-id':'test-correlation'},data:{status:429}});
  try{await publicApi.post('/api/v1/auth/login',{})}catch(error){assert.equal(error.retryAfter,30);assert.equal(error.correlationId,'test-correlation');assert(!error.message.includes('429'))}
  assert.equal(toApiError(new AxiosError('secret transport details')).status,0);
});
test('credentials cannot be sent to per-request upstream overrides or absolute URLs',async()=>{
  setup(()=>({status:200,data:{}}));await assert.rejects(publicApi.post('https://untrusted.example/api/login',{}));
  await assert.rejects(publicApi.post('/api/v1/auth/login',{}, {baseURL:'https://untrusted.example'}));assert.equal(requests.length,0);
});
test('validation normalizes email while preserving passwords and enforcing Unicode/byte limits',()=>{
  const password='a password with spaces ';
  assert.equal(loginSchema.parse({email:' Person@Example.test ',password}).email,'person@example.test');
  assert.equal(registerSchema.parse({name:' Person ',email:user.email,password}).password,password);
  for(const bad of ['a'.repeat(14),'a'.repeat(73),'😀'.repeat(19),' '.repeat(20),'\ud800'.repeat(15)])assert(!newPasswordSchema.safeParse(bad).success);
  assert(newPasswordSchema.safeParse('😀'.repeat(15)).success);assert(newPasswordSchema.safeParse('a'.repeat(72)).success);
  assert(!newPasswordSchema.safeParse('😀'.repeat(19)).error.message.includes('UTF-8'));
});
test('callback fragments are removed once and never moved to query parameters',()=>{
  let replaced;const state={next:true};const location={hash:'#code='+'q'.repeat(43),pathname:'/oauth/callback',search:'?next=%2Flogin'};
  const store=createFragmentStore('code',()=>({location,history:{state,replaceState:(value,_title,url)=>{replaced={value,url};location.hash=''}}}));
  assert.equal(store.snapshot().status,'loading');const stop=store.subscribe(()=>{});assert.equal(store.snapshot().status,'ready');
  assert.deepEqual(replaced,{value:state,url:'/oauth/callback?next=%2Flogin'});stop();store.subscribe(()=>{});assert.equal(store.snapshot().status,'ready');store.clear();assert.equal(store.snapshot().status,'consumed');
});
test('invalid and cancelled callback fragments never yield exchange values',()=>{
  for(const [hash,status] of [['#oauth_error=cancelled','cancelled'],['#code=bad','invalid'],['#code='+'v'.repeat(43)+'&code='+'x'.repeat(43),'invalid'],['','missing']]){
    const store=createFragmentStore('code',()=>({location:{hash,pathname:'/oauth/callback',search:''},history:{state:null,replaceState:()=>{}}}));store.subscribe(()=>{});assert.equal(store.snapshot().status,status);assert.equal(store.snapshot().value,undefined);
  }
});
test('safe return destinations reject open redirects and non-existent screens',()=>{
  for(const path of ['https://evil.example','//evil.example','/\\evil.example','/workspace/platform/settings/audit','/account/billing','/login/../register','/oauth/callback'])assert.equal(safeDestination(path),'/login');
  assert.equal(safeDestination('/verify-email?next=ignored#code=not-forwarded'),'/verify-email');
});

test('workspace return paths preserve the slug and discard credentials and unsupported routes', () => {
  assert.equal(safeDestination('/workspace/platform-ops?token=secret#code=secret'), '/workspace/platform-ops');
  for (const path of ['/workspace/Platform', '/workspace/team--ops', '/workspace/team%2Fops', '/workspace/team/alerts/invalid', `/workspace/${'x'.repeat(101)}`]) {
    assert.equal(safeDestination(path), '/login');
  }
});

test('implemented settings paths survive sign-in without carrying query or fragment data', () => {
  for (const path of [
    '/workspace/platform/settings',
    ...['members','invitations','account','security','sessions','connections','appearance'].map(section => '/workspace/platform/settings/' + section),
    ...['profile','security','sessions','connections','appearance'].map(section => '/account/' + section),
  ]) {
    assert.equal(safeDestination(path + '?token=secret#code=secret'), path);
  }
});

test('settings actions follow role boundaries and protect the last owner', () => {
  assert.deepEqual(managedRoles('OWNER'), ['ADMIN','ENGINEER','VIEWER']);
  assert.deepEqual(managedRoles('ADMIN'), ['ENGINEER','VIEWER']);
  for (const role of ['ENGINEER','VIEWER']) {
    assert.deepEqual(managedRoles(role), []);
    assert.equal(canManageMember(role,'VIEWER',2),false);
  }
  assert.equal(canManageMember('OWNER','OWNER',1),false);
  assert.equal(canManageMember('OWNER','OWNER',2),true);
  assert.equal(canManageMember('ADMIN','ADMIN',2),false);
  assert.equal(canManageMember('ADMIN','ENGINEER',1),true);
});

test('workspace resume uses the accessible membership only when both ID and role match', () => {
  const organization = { id: crypto.randomUUID(), name: 'Platform', slug: 'platform', logo: null, role: 'ENGINEER' };
  const organizations = [organization];
  assert.equal(activeWorkspace(organizations, { id: organization.id, role: 'OWNER' }), undefined);
  assert.equal(activeWorkspace(organizations, { id: crypto.randomUUID(), role: organization.role }), undefined);
  assert.equal(activeWorkspace(organizations, null), undefined);
  assert.equal(workspacePath(activeWorkspace(organizations, organization).slug), '/workspace/platform');
});

test('workspace creation, list and activation use the Gateway contracts', async () => {
  await signedIn();
  const organization = { id:crypto.randomUUID(), name:'Platform', slug:'platform', logo:null, role:'OWNER' };
  setup((_config, request) => request.url.endsWith('/activate')
    ? { status:200, data:body(900,{org_id:organization.id,role:organization.role}) }
    : request.method === 'get' ? { status:200, data:[organization] } : { status:201, data:organization });
  assert.deepEqual(await createOrganization({name:organization.name,slug:organization.slug}), organization);
  assert.deepEqual(await listOrganizations(), [organization]);
  await activateOrganization(organization.id);
  assert.deepEqual(useAuthStore.getState().organization,{id:organization.id,role:organization.role});
  assert.deepEqual(requests[0].body,{name:organization.name,slug:organization.slug});
  assert.equal(requests[2].url,`/api/v1/organizations/${organization.id}/activate`);
  assert.equal(requests[2].body,undefined);
  assert(requests.every((request)=>request.authorization?.startsWith('Bearer ')));
});

test('a protected response from an earlier workspace visit is discarded even after switching back', async () => {
  await signedIn();
  const first = crypto.randomUUID(), second = crypto.randomUUID();
  let openRequest, finishRequest;
  const started = new Promise((resolve) => { openRequest = resolve; });
  const pending = new Promise((resolve) => { finishRequest = resolve; });
  setup((config) => {
    if (config.method === 'get') { openRequest(); return pending; }
    const id = config.url.split('/').at(-2);
    return {status:200,data:body(900,{org_id:id,role:'OWNER'})};
  });
  await activateOrganization(first);
  const outdated = assert.rejects(listOrganizations(), {status:409});
  await started;
  await activateOrganization(second);
  await activateOrganization(first);
  finishRequest({status:200,data:[]});
  await outdated;
});

test('invitation responses send a token only in the authenticated request body', async () => {
  await signedIn();
  const accepted = { organizationId:crypto.randomUUID(), membershipId:crypto.randomUUID(), role:'ENGINEER' };
  const token = 'v'.repeat(43);
  setup((_config, request) => request.url.endsWith('/accept') ? {status:200,data:accepted} : {status:204});
  assert.deepEqual(await acceptInvitation(token),accepted);
  await rejectInvitation(token);
  assert.deepEqual(requests.map(({url,body})=>({url,body})), [
    {url:'/api/v1/invitations/accept',body:{token}},
    {url:'/api/v1/invitations/reject',body:{token}},
  ]);
  assert(requests.every((request)=>request.authorization));
});

test('pending invitations restore only the clean path and remain out of localStorage', () => {
  const token = 'q'.repeat(43);
  savePendingInvitation(token);
  assert.equal(getPendingInvitation(),token);
  assert.equal(afterSignIn(),'/invitations/accept');
  assert.equal(safeDestination('/invitations/accept?token=secret#token=secret'),'/invitations/accept');
  assert(![...values.values()].some((entry)=>entry.includes(token)));
  clearPendingInvitation();
  assert.equal(tabValues.size,0);
  assert.equal(afterSignIn(),'/login');
});

test('fragment removal failure never exposes a value for exchange',()=>{
  const store=createFragmentStore('code',()=>({location:{hash:'#code='+'q'.repeat(43),pathname:'/oauth/callback',search:''},history:{state:null,replaceState:()=>{throw Error('denied')}}}));
  store.subscribe(()=>{});assert.equal(store.snapshot().status,'invalid');assert.equal(store.snapshot().value,undefined);
});


test('return destinations cannot persist credentials from query strings',()=>{
  assert.equal(safeDestination('/login?accessToken=must-not-be-stored'),'/login');
  assert.equal(safeDestination('/verify-email?token=must-not-be-stored#code=secret'),'/verify-email');
});


test('a refresh cannot replay an old request under a different account',async()=>{
  await signedIn();let reads=0;
  const other=crypto.randomUUID();
  respond=(config)=>{
    if(config.url.endsWith('/refresh')){
      const next=body();next.user={...user,id:other};
      next.accessToken=[Buffer.from('{}').toString('base64url'),Buffer.from(JSON.stringify({sub:other,exp:Math.floor(Date.now()/1000)+900})).toString('base64url'),'synthetic'].join('.');
      return{status:200,data:next};
    }
    reads++;return{status:401,data:{status:401}};
  };
  await assert.rejects(api.get('/api/v1/auth/sessions'),error=>error.status===409);
  assert.equal(reads,1);assert.equal(useAuthStore.getState().user.id,other);
});

test('a refresh cannot replay an old request after tenant/role context changes',async()=>{
  await signedIn();let reads=0;
  respond=(config)=>{
    if(config.url.endsWith('/refresh')){
      const next=body();next.accessToken=[Buffer.from('{}').toString('base64url'),Buffer.from(JSON.stringify({sub:user.id,org_id:crypto.randomUUID(),role:'ADMIN',exp:Math.floor(Date.now()/1000)+900})).toString('base64url'),'synthetic'].join('.');
      return{status:200,data:next};
    }
    reads++;return{status:401,data:{status:401}};
  };
  await assert.rejects(api.get('/api/v1/auth/sessions'),error=>error.status===409);assert.equal(reads,1);
});

test('workspace details and a confirmed slug update refresh the list without notifying on errors', async () => {
  await signedIn();
  const workspace = { id: crypto.randomUUID(), name: 'Platform', slug: 'platform', logo: null, role: 'OWNER' };
  const changed = { ...workspace, slug: 'platform-ops' };
  const values = { name: changed.name, slug: changed.slug, logo: '' };
  const client = new QueryClient();
  const key = ['organizations', 'list', authScope(useAuthStore.getState())];
  client.setQueryData(key,[workspace]);
  const options = workspaceManagementOptions(workspace.id,['workspace-management','fixture',workspace.id],client);
  const id = 'workspace-' + workspace.id + '-update';
  setup((config) => config.method === 'get' ? {status:200,data:workspace} : {status:409});
  assert.deepEqual(await management.getWorkspace(workspace.id),workspace);
  await assert.rejects(client.getMutationCache().build(client,options).execute({type:'update',values}), {status:409});
  assert(!toast.getToasts().some((event)=>event.id===id));
  respond=()=>({status:200,data:changed});
  const saved = await client.getMutationCache().build(client,options).execute({type:'update',values});
  assert.equal(workspacePath(saved.slug),'/workspace/platform-ops');
  assert.deepEqual(client.getQueryData(key),[changed]);
  assert.deepEqual(requests.at(-1).body,values);
  assert.equal(toast.getToasts().filter((event)=>event.id===id).length,1);
  client.clear();
});

test('member actions and ownership use the existing resource and body contracts',async()=>{
  await signedIn();
  const id=crypto.randomUUID();
  const member={id:crypto.randomUUID(),userId:crypto.randomUUID(),name:'Member',email:'member@example.test',role:'ENGINEER',active:true};
  setup((config)=>config.method==='get'?{status:200,data:[member]}:
    config.method==='patch'?{status:200,data:{...member,role:'VIEWER'}}:{status:204});
  assert.deepEqual(await management.listMembers(id),[member]);
  assert.equal((await management.updateMemberRole(id,member.id,'VIEWER')).role,'VIEWER');
  await assert.rejects(management.updateMemberRole(id,member.id,'OWNER'));
  await management.transferOwnership(id,member.id);
  await management.removeMember(id,member.id);
  await management.deactivateWorkspace(id);
  const root='/api/v1/organizations/'+id;
  assert.deepEqual(requests.map(({method,url,body})=>[method,url,body]),[
    ['get',root+'/members',undefined],['patch',root+'/members/'+member.id,{role:'VIEWER'}],
    ['post',root+'/transfer-ownership',{memberId:member.id}],['delete',root+'/members/'+member.id,undefined],['delete',root,undefined],
  ]);
});

test('invitation listing uses zero-based slices and lifecycle writes use documented methods',async()=>{
  await signedIn();
  const id=crypto.randomUUID();
  const invite={id:crypto.randomUUID(),email:'member@example.test',role:'ENGINEER',status:'PENDING',expiresAt:'2026-12-15T00:00:00Z'};
  setup((config)=> config.method==='get'?{status:200,data:{items:[invite],page:1,size:20,hasNext:true}}:
    config.method==='post'?{status:200,data:invite}:{status:204});
  assert.equal((await management.listInvitations(id,1)).hasNext,true);
  assert.deepEqual(requests[0].params,{page:1,size:20});
  await management.sendInvitation(id,{email:invite.email,role:invite.role});
  await management.resendInvitation(id,invite.id);
  await management.revokeInvitation(id,invite.id);
  assert.deepEqual(requests.map(({method,body})=>[method,body]),[
    ['get',undefined],['post',{email:invite.email,role:invite.role}],['post',undefined],['delete',undefined],
  ]);
  assert(requests[2].url.endsWith('/'+invite.id+'/resend'));
});

test('session list and individual revocation leave non-current sessions scoped and clear the current one', async () => {
  await signedIn();
  const remote = crypto.randomUUID();
  setup((config)=>config.method==='get'?{status:200,data:[{id:sid,userAgent:null,ipAddress:null,createdAt:'2026-12-12T00:00:00Z',expiresAt:'2026-12-19T00:00:00Z'}]}:{status:204});
  assert.equal((await sessions.listSessions())[0].id,sid);
  await sessions.revokeSession(remote,false);
  assert.equal(useAuthStore.getState().status,'authenticated');
  await sessions.revokeSession(sid,true);
  assert.equal(useAuthStore.getState().status,'anonymous');
  await signedIn();
  setup(()=>({status:204}));
  await sessions.revokeAllSessions();
  assert.equal(requests[0].url,'/api/v1/auth/logout-all');
  assert(requests[0].authorization);
  assert.equal(useAuthStore.getState().status,'anonymous');
});

test('connection reauthentication and linking use trusted provider URLs, browser protection and one-use memory proofs',async()=>{
  await signedIn();
  const token='t'.repeat(43);
  const target='https://github.com/login/oauth/authorize?state=fixture';
  setup((config)=>config.url.endsWith('/link')||config.url.endsWith('/github/reauthenticate')?
    {status:200,data:{authorizationUrl:target}}:{status:200,data:{reauthenticationToken:token,expiresIn:300}});
  const proof=await connections.reauthenticatePassword('current password');
  const mode={mode:'reauth',user:user.id,family:sid,deadline:Date.now()+60000};
  assert.equal(await connections.startProviderReauthentication('github'),target);
  await completeConnectionFlow('c'.repeat(43),mode);
  assert(hasConnectionProof());
  assert.equal(takeConnectionProof(),proof.reauthenticationToken);
  assert.equal(takeConnectionProof(),undefined);
  assert.equal(await connections.startProviderLink('github',proof.reauthenticationToken),target);
  const savedAccess = useAuthStore.getState().accessToken;
  const linked = {status:'linked',accountId:crypto.randomUUID(),provider:'github'};
  respond = () => ({status:200,data:linked});
  assert.deepEqual(await completeConnectionFlow('e'.repeat(43),{...mode,mode:'link'}),{mode:'link',connection:linked});
  assert.equal(useAuthStore.getState().accessToken,savedAccess);
  assert(requests.every((entry)=>entry.csrf==='1'));
  assert(!requests.find((entry)=>entry.url.endsWith('/exchange')).authorization);
  assert.throws(()=>connections.trustedAuthorizationUrl('github','https://github.com.evil.test/login/oauth/authorize'));
  assert(![...values.values(),...tabValues.values()].some((value)=>value.includes(token)));
  await assert.rejects(completeConnectionFlow('d'.repeat(43),{...mode,family:crypto.randomUUID()}),{status:409});
});

test('unlink sends a protected DELETE with proof and invalidates after success only',async()=>{
  await signedIn();
  const id=crypto.randomUUID(), token='p'.repeat(43);
  setup(()=>({status:403}));
  await assert.rejects(connections.unlinkConnection(id,token),{status:403});
  assert.equal(useAuthStore.getState().status,'authenticated');
  assert.equal(requests.length,1);
  respond=()=>({status:204});
  await connections.unlinkConnection(id,token);
  assert.deepEqual(requests.at(-1).body,{reauthenticationToken:token});
  assert.equal(requests.at(-1).csrf,'1');
  assert.equal(useAuthStore.getState().status,'anonymous');
});
