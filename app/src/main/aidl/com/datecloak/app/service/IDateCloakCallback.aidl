package com.datecloak.app.service;

oneway interface IDateCloakCallback {
    void onEvent(String eventJson);
}
