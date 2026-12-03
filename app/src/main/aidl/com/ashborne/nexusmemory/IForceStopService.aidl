package com.ashborne.nexusmemory;

interface IForceStopService {
    int forceStopPackage(String packageName);
    int forceStopPackages(in String[] packageNames);
    void destroy();
    String getRunningRamSummary();
}
