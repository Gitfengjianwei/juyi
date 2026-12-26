package dev.codex.pickup;

import org.json.JSONException;
import org.json.JSONObject;

record Order(String title, String date, String price, State state, String code, String logistics,
             String carrier, String trackingNo, String contactPhone, String recipient, String recipientPhone) {
    Order(String title, String date, String price, State state, String code, String logistics) {
        this(title, date, price, state, code, logistics, "", "", "", "", "");
    }
    Order(String title, String date, String price, State state, String code) {
        this(title, date, price, state, code, "", "", "", "", "", "");
    }
    enum State {
        PICKUP("待取件"), SHIPPING("运输中"), SIGNED("已签收"), UNKNOWN("状态待核对");
        final String label;
        State(String label) { this.label = label; }
    }

    boolean overlaps(Order other) {
        return ScreenText.compact(title).equals(ScreenText.compact(other.title))
            && (state == other.state || state == State.UNKNOWN || other.state == State.UNKNOWN)
            && (date.isEmpty() || other.date.isEmpty() || date.equals(other.date))
            && (price.isEmpty() || other.price.isEmpty() || price.equals(other.price))
            && (code.isEmpty() || other.code.isEmpty() || code.equals(other.code));
    }

    JSONObject json() throws JSONException {
        return new JSONObject().put("title", title).put("date", date).put("price", price)
            .put("state", state.name()).put("code", code).put("logistics", logistics)
            .put("carrier", carrier).put("trackingNo", trackingNo).put("contactPhone", contactPhone)
            .put("recipient", recipient).put("recipientPhone", PhoneInfo.canonicalRecipientPhone(recipientPhone));
    }

    static Order fromJson(JSONObject json) {
        return new Order(json.optString("title"), json.optString("date"), json.optString("price"),
            State.valueOf(json.optString("state", "UNKNOWN")), json.optString("code"), json.optString("logistics"),
            json.optString("carrier"), json.optString("trackingNo"), json.optString("contactPhone"),
            json.optString("recipient"), PhoneInfo.canonicalRecipientPhone(json.optString("recipientPhone")));
    }

    record Station(String name, String address, String tel) {
        Station(String name, String address) { this(name, address, ""); }
        JSONObject json() throws JSONException {
            return new JSONObject().put("name", name).put("address", address).put("tel", tel);
        }
    }
}
