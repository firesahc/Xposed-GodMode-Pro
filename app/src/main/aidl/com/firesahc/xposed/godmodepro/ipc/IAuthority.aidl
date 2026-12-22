package com.firesahc.xposed.godmodepro.ipc;

import com.firesahc.xposed.godmodepro.ipc.ITarget;
import com.firesahc.xposed.godmodepro.ipc.IResult;
interface IAuthority {
    void registerTarget(String appId, ITarget target);
    List<String> targets();
    ITarget select(String id, IBinder token);
    void release(IBinder token);
    void change(IBinder token, String requestId, String encodedRule, IResult result);
    void refreshRules(String appId, String ruleId);
}
