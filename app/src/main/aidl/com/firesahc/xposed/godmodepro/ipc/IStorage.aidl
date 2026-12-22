package com.firesahc.xposed.godmodepro.ipc;

import android.os.Bundle;
interface IStorage {
    Bundle transactRules(String appId, String requestId, String addRule, String removeId);
}
