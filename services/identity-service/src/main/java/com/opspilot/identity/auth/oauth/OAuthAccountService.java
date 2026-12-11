package com.opspilot.identity.auth.oauth;

import java.net.InetAddress;
import java.time.*;
import java.util.*;
import com.opspilot.identity.account.entity.Account;
import com.opspilot.identity.account.enums.Provider;
import com.opspilot.identity.account.repository.AccountRepository;
import com.opspilot.identity.auth.service.LoginService;
import com.opspilot.identity.config.OAuthProperties;
import com.opspilot.identity.session.repository.SessionRepository;
import com.opspilot.identity.user.entity.User;
import com.opspilot.identity.user.repository.UserRepository;
import com.opspilot.identity.verification.service.RecoveryService;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class OAuthAccountService {
    private final UserRepository users;
    private final AccountRepository accounts;
    private final SessionRepository sessions;
    private final LoginService login;
    private final RecoveryService recovery;
    private final PasswordEncoder passwords;
    private final OAuthProperties properties;
    private final Clock clock;
    public OAuthAccountService(UserRepository users, AccountRepository accounts, SessionRepository sessions,
            LoginService login, RecoveryService recovery, PasswordEncoder passwords, OAuthProperties properties, Clock clock) {
        this.users=users;this.accounts=accounts;this.sessions=sessions;this.login=login;this.recovery=recovery;
        this.passwords=passwords;this.properties=properties;this.clock=clock;
    }
    public record Completion(Object response, String refresh) {
        @Override public String toString(){return "OAuthCompletion[redacted]";}
    }
    public record AccountView(UUID id,String provider,boolean usable,Instant createdAt) {}
    public record LinkResult(String status,UUID accountId,String provider) {}

    public OAuthData.Grant passwordProof(UUID user,UUID sid,String password) {
        User owner=active(user,sid);
        var credential=accounts.findByProviderAndAccountId(Provider.CREDENTIAL,user.toString()).orElse(null);
        if(credential==null||!user.equals(credential.getUserId())||!usable(credential)
                ||password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>72
                ||!passwords.matches(password,credential.getPasswordHash()))throw OAuthFailure.forbidden();
        return new OAuthData.Grant(owner.getId(),family(user,sid),clock.instant().plusSeconds(properties.reauthSeconds()));
    }
    public OAuthData.Grant validateGrant(UUID user,UUID sid,OAuthData.Grant grant) {
        active(user,sid);UUID family=family(user,sid);
        if(!user.equals(grant.user())||!family.equals(grant.family())||!grant.until().isAfter(clock.instant()))throw OAuthFailure.forbidden();
        return grant;
    }
    public Completion complete(OAuthData.Exchange exchange,InetAddress ip,String agent,OAuthStore store,String browser) {
        var identity=exchange.identity();var state=exchange.state();var provider=Provider.valueOf(identity.provider().toUpperCase(Locale.ROOT));
        if(!state.mode().equals("LOGIN")) {
            if(state.user()==null||state.family()==null)throw OAuthFailure.invalid();
            active(state.user(),state.family());
            if(state.mode().equals("REAUTH")) {
                var account=accounts.findByProviderAndAccountId(provider,identity.subject()).orElseThrow(OAuthFailure::forbidden);
                if(!state.user().equals(account.getUserId()))throw OAuthFailure.forbidden();
                var grant=new OAuthData.Grant(state.user(),state.family(),clock.instant().plusSeconds(properties.reauthSeconds()));
                String proof=store.put("grant","grant",browser,grant,properties.reauthSeconds());
                return new Completion(new OAuthDtos.Proof(proof,properties.reauthSeconds()),null);
            }
            if(!state.mode().equals("LINK")||state.recentUntil()==null||!state.recentUntil().isAfter(clock.instant()))throw OAuthFailure.forbidden();
            var existing=accounts.findByProviderAndAccountId(provider,identity.subject());
            if(existing.isPresent()&&!state.user().equals(existing.get().getUserId()))throw OAuthFailure.conflict();
            Account linked=existing.orElseGet(()->account(state.user(),identity));
            accounts.saveAndFlush(linked);
            return new Completion(new LinkResult("linked",linked.getId(),identity.provider()),null);
        }
        var ownerId=accounts.ownerOf(provider,identity.subject());
        User owner;
        if(ownerId.isPresent()) {
            owner=users.lockById(ownerId.get()).filter(u->u.isActive()).orElseThrow(()->new OAuthFailure(HttpStatus.UNAUTHORIZED,"Authentication failed."));
            if(accounts.findByProviderAndAccountId(provider,identity.subject()).filter(a->a.getUserId().equals(owner.getId())).isEmpty())throw OAuthFailure.invalid();
        } else {
            // Email is never authority for account merging or linking.
            if(users.findByEmail(identity.email()).isPresent())throw OAuthFailure.conflict();
            owner=new User();owner.setName(identity.name());owner.setEmail(identity.email());owner.setEmailVerified(identity.verified());
            users.saveAndFlush(owner);accounts.saveAndFlush(account(owner.getId(),identity));
            if(!owner.isEmailVerified())recovery.registered(owner);
        }
        var result=login.issueSession(owner.getId(),ip,agent);
        return new Completion(result.response(),result.refreshToken());
    }
    @Transactional(readOnly=true)
    public List<AccountView> list(UUID user) {
        return accounts.findAllByUserId(user).stream().map(a->new AccountView(a.getId(),a.getProvider().value(),usable(a),a.getCreatedAt())).toList();
    }
    public void unlink(UUID user,UUID sid,UUID id,OAuthData.Grant grant) {
        validateGrant(user,sid,grant);
        var owned=accounts.findAllByUserId(user);
        var target=owned.stream().filter(a->a.getId().equals(id)).findFirst().orElseThrow(()->new OAuthFailure(HttpStatus.NOT_FOUND,"Connected account not found."));
        if(target.getProvider()==Provider.CREDENTIAL)throw new OAuthFailure(HttpStatus.BAD_REQUEST,"Credential removal is not supported here.");
        if(owned.stream().noneMatch(a->!a.getId().equals(id)&&usable(a)))throw new OAuthFailure(HttpStatus.CONFLICT,"Cannot remove the last usable authentication method.");
        accounts.delete(target);accounts.flush();sessions.revokeAll(user,clock.instant());
    }
    private Account account(UUID user,OAuthData.Identity identity) {
        Account a=new Account();a.setUserId(user);a.setProvider(Provider.valueOf(identity.provider().toUpperCase(Locale.ROOT)));a.setAccountId(identity.subject());return a;
    }
    private User active(UUID user,UUID sid) {
        var owner=users.lockById(user).filter(u->u.isActive()).orElseThrow(OAuthFailure::forbidden);
        if(sessions.currentForJwt(user,sid,clock.instant()).isEmpty())throw OAuthFailure.forbidden();return owner;
    }
    public UUID currentFamily(UUID user,UUID sid) { active(user,sid);return family(user,sid); }
    private UUID family(UUID user,UUID sid) { return sessions.currentForJwt(user,sid,clock.instant()).orElseThrow(OAuthFailure::forbidden).getFamilyId(); }
    private boolean usable(Account account) {
        if(account.getProvider()==Provider.CREDENTIAL)return account.getPasswordHash()!=null&&account.getPasswordHash().matches("^\\$2[aby]\\$(0[4-9]|[12][0-9]|3[01])\\$[./A-Za-z0-9]{53}$");
        var config=properties.providers().get(account.getProvider().value());return config!=null&&config.enabled();
    }
}
