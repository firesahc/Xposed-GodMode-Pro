package com.firesahc.xposed.godmodepro.ipc;

import com.firesahc.xposed.godmodepro.ipc.ITarget;
import com.firesahc.xposed.godmodepro.ipc.ILogIngress;
import com.firesahc.xposed.godmodepro.ipc.ILogPolicy;
import com.firesahc.xposed.godmodepro.ipc.IResult;
interface IAuthority {
    void registerTarget(String appId, ITarget target);
    List<String> targets();
    // originalTarget pins the registered Binder when resuming a picker, otherwise null.
    ITarget select(String id, IBinder token, long expectedRevision, IBinder originalTarget);
    void release(IBinder token);
    void change(IBinder token, String requestId, String encodedRule, IResult result);
    void refreshRules(String appId, String ruleId);
    void reportFocus(String appId, ITarget target, boolean visible, boolean focused);
    String foreground();
    ITarget follow(String id, IBinder token, long expectedRevision, IBinder originalTarget);
    List<String> visibleTargets();
    void expireGrant(IBinder token);
    ILogIngress openDiagnostics(String appId, ITarget target, int schema, ILogPolicy observer);
    void refreshDiagnostics();
    // A positive acknowledgement distinguishes an accepted refresh from an older peer's empty reply.
    boolean refreshRuleBatch(String appId, in String[] changedRuleIds);
    long grantRevision();
}
