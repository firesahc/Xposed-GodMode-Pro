package com.firesahc.xposed.godmodepro.ipc;

import com.firesahc.xposed.godmodepro.ipc.IResult;
oneway interface ITarget {
    void snapshot(long revision, in List<String> rules);
    void authorize(IBinder token, int controllerUid);
    void command(IBinder token, String action, IResult result);
    void authorizeForeground(IBinder token, int controllerUid);
}
