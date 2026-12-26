package dev.codex.pickup;

import java.util.List;
import java.util.Map;

interface ScanSource {
    Result scan(ScanSession session) throws Exception;

    record Result(List<Order> orders, Map<String, Order.Station> stations, int expected, boolean complete) {}
}
