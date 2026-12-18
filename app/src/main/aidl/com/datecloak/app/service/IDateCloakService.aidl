package com.datecloak.app.service;

import com.datecloak.app.service.IDateCloakCallback;

interface IDateCloakService {
    void destroy() = 16777114;
    String getInfo() = 1;
    String listDir(String requestJson) = 2;
    void startScan(String requestJson, IDateCloakCallback cb) = 3;
    void startApply(String requestJson, IDateCloakCallback cb) = 4;
    void cancel(String jobId) = 5;
    void shutdown() = 6;
    String mediaIndex(String requestJson) = 7;
    byte[] thumbnail(String path, int maxSize) = 8;
}
