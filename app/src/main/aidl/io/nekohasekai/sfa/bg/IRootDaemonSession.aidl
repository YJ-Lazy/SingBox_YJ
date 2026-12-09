package io.nekohasekai.sfa.bg;

interface IRootDaemonSession {
    String getStatus();
    void close();
}
