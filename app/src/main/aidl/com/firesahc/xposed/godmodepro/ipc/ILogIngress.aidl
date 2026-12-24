package com.firesahc.xposed.godmodepro.ipc;

interface ILogIngress {
    String[] policy();
    int offer(long generation, long version, in byte[] batch);
}
