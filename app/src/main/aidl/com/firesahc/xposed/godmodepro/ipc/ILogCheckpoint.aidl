package com.firesahc.xposed.godmodepro.ipc;

oneway interface ILogCheckpoint {
    void finished(boolean synced);
}
