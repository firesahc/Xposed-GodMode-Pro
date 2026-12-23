package com.firesahc.xposed.godmodepro.ipc;

import android.os.Bundle;
interface IStorageV2 {
    Bundle transactRules(String appId, String requestId, String addRule, String removeId);
}
