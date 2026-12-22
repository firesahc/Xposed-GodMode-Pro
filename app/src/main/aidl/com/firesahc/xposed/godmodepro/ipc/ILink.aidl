package com.firesahc.xposed.godmodepro.ipc;

import com.firesahc.xposed.godmodepro.ipc.IAuthority;
oneway interface ILink {
    void connected(int protocol, IAuthority authority);
}
