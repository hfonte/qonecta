package com.headqlink.link;

import com.andrerinas.openheadunit.R;

import org.json.JSONException;
import org.json.JSONObject;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Uma ordem ao carro pela cloud da Leapmotor (widget «Carro», «O meu carro», «Rota» e voz).
 * Inclui os comandos base de leapmotor-api / leapmotor-ha e os comandos extra portados de
 * LeapMotor Mate v5.4.2 (ProtossBlaster, AGPL-3.0): vidros, cortina panorâmica, bancos aquecidos/ventilados,
 * volante aquecido, espelhos aquecidos, preparar carro num toque (360) e enviar destino ao GPS do carro (180).
 */
final class CarCommand {
    enum Kind {
        LOCK, UNLOCK, TRUNK_OPEN, TRUNK_CLOSE, CLIMATE_ON, CLIMATE_OFF, DEFROST, FIND, CABLE_UNLOCK,
        BATTERY_HEAT_ON, BATTERY_HEAT_OFF,
        WINDOWS_OPEN, WINDOWS_VENT, WINDOWS_CLOSE,
        SUNSHADE_OPEN, SUNSHADE_CLOSE,
        SEAT_HEAT, SEAT_VENT,
        STEERING_HEAT_ON, STEERING_HEAT_OFF,
        MIRROR_HEAT_ON, MIRROR_HEAT_OFF,
        PREPARE_CAR,
        SEND_DESTINATION
    }

    /** Clima: automático (el coche decide), frío o calefacción. */
    enum Mode { AUTO, COLD, HEAT }

    static final int TEMP_MIN = 18;
    static final int TEMP_MAX = 32;
    static final int TEMP_DEFAULT = 22;

    final Kind kind;
    /** Clima / Preparar: temperatura pedida (°C). */
    final int tempC;
    /** Clima / Preparar: modo. */
    final Mode mode;
    /** Bancos: true = condutor (left_front), false = passageiro (right_front). */
    final boolean seatDriver;
    /** Bancos: nível 0..3. */
    final int seatLevel;
    /** Destino GPS (cmdId 180). */
    final String destName;
    final String destAddress;
    final double destLat;
    final double destLon;

    CarCommand(Kind kind) {
        this(kind, TEMP_DEFAULT, Mode.AUTO, true, 0, "", "", Double.NaN, Double.NaN);
    }

    CarCommand(Kind kind, int tempC) {
        this(kind, tempC, Mode.AUTO, true, 0, "", "", Double.NaN, Double.NaN);
    }

    CarCommand(Kind kind, int tempC, Mode mode) {
        this(kind, tempC, mode, true, 0, "", "", Double.NaN, Double.NaN);
    }

    private CarCommand(Kind kind, int tempC, Mode mode, boolean seatDriver, int seatLevel,
                       String destName, String destAddress, double destLat, double destLon) {
        this.kind = kind;
        this.tempC = Math.max(TEMP_MIN, Math.min(TEMP_MAX, tempC));
        this.mode = mode == null ? Mode.AUTO : mode;
        this.seatDriver = seatDriver;
        this.seatLevel = Math.max(0, Math.min(3, seatLevel));
        this.destName = destName == null ? "" : destName;
        this.destAddress = destAddress == null ? "" : destAddress;
        this.destLat = destLat;
        this.destLon = destLon;
    }

    static CarCommand seat(boolean heat, boolean driver, int level) {
        return new CarCommand(heat ? Kind.SEAT_HEAT : Kind.SEAT_VENT, TEMP_DEFAULT, Mode.AUTO,
                driver, level, "", "", Double.NaN, Double.NaN);
    }

    static CarCommand prepare(int tempC, Mode mode) {
        return new CarCommand(Kind.PREPARE_CAR, tempC, mode, true, 2, "", "", Double.NaN, Double.NaN);
    }

    static CarCommand destination(String name, String address, double lat, double lon) {
        String cleanName = (name == null || name.trim().isEmpty()) ? "Destino" : name.trim();
        String cleanAddr = (address == null || address.trim().isEmpty()) ? cleanName : address.trim();
        return new CarCommand(Kind.SEND_DESTINATION, TEMP_DEFAULT, Mode.AUTO, true, 0,
                cleanName, cleanAddr, lat, lon);
    }

    /** O que abre o carro pede confirmação. */
    boolean needsConfirm() {
        return kind == Kind.UNLOCK || kind == Kind.TRUNK_OPEN || kind == Kind.CABLE_UNLOCK
                || kind == Kind.WINDOWS_OPEN || kind == Kind.WINDOWS_VENT;
    }

    String cmdId() {
        switch (kind) {
            case LOCK:
            case UNLOCK:
                return LeapApi.CMD_LOCK;
            case TRUNK_OPEN:
            case TRUNK_CLOSE:
                return LeapApi.CMD_TRUNK;
            case FIND:
                return LeapApi.CMD_FIND;
            case CABLE_UNLOCK:
                return LeapApi.CMD_CHARGE_CABLE;
            case BATTERY_HEAT_ON:
            case BATTERY_HEAT_OFF:
                return LeapApi.CMD_BATTERY_HEAT;
            case WINDOWS_OPEN:
            case WINDOWS_VENT:
            case WINDOWS_CLOSE:
                return LeapApi.CMD_WINDOWS;
            case SUNSHADE_OPEN:
            case SUNSHADE_CLOSE:
                return LeapApi.CMD_SUNSHADE;
            case SEAT_HEAT:
                return LeapApi.CMD_SEAT_HEAT;
            case SEAT_VENT:
                return LeapApi.CMD_SEAT_VENT;
            case STEERING_HEAT_ON:
            case STEERING_HEAT_OFF:
                return LeapApi.CMD_STEERING_HEAT;
            case MIRROR_HEAT_ON:
            case MIRROR_HEAT_OFF:
                return LeapApi.CMD_MIRROR_HEAT;
            case PREPARE_CAR:
                return LeapApi.CMD_PREPARE_CAR;
            case SEND_DESTINATION:
                return LeapApi.CMD_DESTINATION;
            default:
                return LeapApi.CMD_CLIMATE;
        }
    }

    String content(String carType, double interiorC) {
        switch (kind) {
            case LOCK:
                return "{\"value\":\"lock\"}";
            case UNLOCK:
                return "{\"value\":\"unlock\"}";
            case TRUNK_OPEN:
            case FIND:
                return "{\"value\":\"true\"}";
            case TRUNK_CLOSE:
                return "{\"value\":\"false\"}";
            case CABLE_UNLOCK:
                return "{\"operation\":\"unlock\"}";
            case BATTERY_HEAT_ON:
                return "{\"value\":\"ptcon\"}";
            case BATTERY_HEAT_OFF:
                return "{\"value\":\"ptcoff\"}";
            case WINDOWS_OPEN:
                return "{\"value\":\"10\"}";
            case WINDOWS_VENT:
                return "{\"value\":\"2\"}";
            case WINDOWS_CLOSE:
                return "{\"value\":\"0\"}";
            case SUNSHADE_OPEN:
                return "{\"value\":\"10\"}";
            case SUNSHADE_CLOSE:
                return "{\"value\":\"0\"}";
            case SEAT_HEAT:
            case SEAT_VENT:
                return String.format(Locale.ROOT, "{\"position\":\"%s\",\"level\":\"%d\"}",
                        seatDriver ? "left_front" : "right_front", seatLevel);
            case STEERING_HEAT_ON:
                return "{\"level\":\"2\"}";
            case STEERING_HEAT_OFF:
                return "{\"level\":\"1\"}";
            case MIRROR_HEAT_ON:
                return "{\"value\":\"2\"}";
            case MIRROR_HEAT_OFF:
                return "{\"value\":\"1\"}";
            case PREPARE_CAR:
                return preparePayload(interiorC);
            case SEND_DESTINATION:
                return destinationPayload();
            case DEFROST:
                return climate("in", "hot", 32, 7, 1);
            case CLIMATE_OFF:
                return CarCloudStore.isT03(carType)
                        ? "{\"circle\":\"out\",\"mode\":\"wind\",\"operate\":\"off\",\"position\":\"all\",\"temperature\":\"26\",\"windlevel\":\"3\",\"wshld\":\"0\"}"
                        : "{\"operate\":\"off\"}";
            default:
                switch (mode) {
                    case COLD:
                        return climate("out", "cold", "manual", tempC, 4, 0);
                    case HEAT:
                        return climate("out", "hot", "manual", tempC, 4, 0);
                    default:
                        boolean hot = !Double.isNaN(interiorC) && interiorC < tempC;
                        return climate("out", hot ? "hot" : "cold", "auto", tempC, 3, 0);
                }
        }
    }

    private String preparePayload(double interiorC) {
        try {
            JSONObject root = new JSONObject();
            JSONObject ac = new JSONObject();
            boolean hot = mode == Mode.HEAT || (mode == Mode.AUTO && !Double.isNaN(interiorC) && interiorC < tempC);
            boolean cold = mode == Mode.COLD || (mode == Mode.AUTO && !hot);
            ac.put("enable", true);
            ac.put("circle", "out");
            ac.put("mode", hot ? "hot" : "cold");
            ac.put("operate", mode == Mode.AUTO ? "auto" : "manual");
            ac.put("position", "all");
            ac.put("temperature", String.valueOf(tempC));
            ac.put("windlevel", mode == Mode.AUTO ? "3" : "4");
            ac.put("wshld", hot ? "1" : "0");
            root.put("air_condition", ac);

            if (mode == Mode.HEAT) {
                JSONObject seats = new JSONObject();
                seats.put("enable", true);
                seats.put("driver", "2");
                seats.put("copilot", "0");
                seats.put("left_rear", "0");
                seats.put("right_rear", "0");
                root.put("seat_setting", seats);

                JSONObject wheel = new JSONObject();
                wheel.put("enable", true);
                wheel.put("level", "2");
                root.put("steeringWheelHeatCtrl", wheel);

                JSONObject mirror = new JSONObject();
                mirror.put("enable", true);
                mirror.put("value", "2");
                root.put("rearMirrorHeating", mirror);
            } else if (cold && mode == Mode.COLD) {
                JSONObject seats = new JSONObject();
                seats.put("enable", true);
                seats.put("driver", "12");
                seats.put("copilot", "0");
                seats.put("left_rear", "0");
                seats.put("right_rear", "0");
                root.put("seat_setting", seats);
            }
            return root.toString();
        } catch (JSONException e) {
            return climate("out", mode == Mode.HEAT ? "hot" : "cold", "auto", tempC, 3, 0);
        }
    }

    private String destinationPayload() {
        try {
            JSONObject o = new JSONObject();
            o.put("address", sanitizeText(destAddress));
            o.put("addressname", sanitizeText(destName));
            o.put("latitude", String.format(Locale.ROOT, "%.6f", destLat));
            o.put("longitude", String.format(Locale.ROOT, "%.6f", destLon));
            o.put("linenum", "0");
            return o.toString();
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String sanitizeText(String s) {
        if (s == null) return "";
        String clean = s.replaceAll("[\\x00-\\x1F]", " ").trim();
        return clean.length() > 256 ? clean.substring(0, 256) : clean;
    }

    private static String climate(String circle, String mode, int temp, int wind, int wshld) {
        return climate(circle, mode, "manual", temp, wind, wshld);
    }

    private static String climate(String circle, String mode, String operate, int temp, int wind, int wshld) {
        return String.format(Locale.ROOT, "{\"circle\":\"%s\",\"mode\":\"%s\",\"operate\":\"%s\",\"position\":\"all\","
                + "\"temperature\":\"%d\",\"windlevel\":\"%d\",\"wshld\":\"%d\"}", circle, mode, operate, temp, wind, wshld);
    }

    String label() {
        switch (kind) {
            case LOCK:
                return Str.get(R.string.hql_cc_lock);
            case UNLOCK:
                return Str.get(R.string.hql_cc_unlock);
            case TRUNK_OPEN:
                return Str.get(R.string.hql_cc_trunk_open);
            case TRUNK_CLOSE:
                return Str.get(R.string.hql_cc_trunk_close);
            case CLIMATE_OFF:
                return Str.get(R.string.hql_cc_climate_off);
            case DEFROST:
                return Str.get(R.string.hql_cc_defrost);
            case FIND:
                return Str.get(R.string.hql_cc_find);
            case CABLE_UNLOCK:
                return Str.get(R.string.hql_cc_cable_unlock);
            case BATTERY_HEAT_ON:
                return Str.get(R.string.hql_cc_battery_heat_on);
            case BATTERY_HEAT_OFF:
                return Str.get(R.string.hql_cc_battery_heat_off);
            case WINDOWS_OPEN:
                return Str.get(R.string.hql_cc_windows_open);
            case WINDOWS_VENT:
                return Str.get(R.string.hql_cc_windows_vent);
            case WINDOWS_CLOSE:
                return Str.get(R.string.hql_cc_windows_close);
            case SUNSHADE_OPEN:
                return Str.get(R.string.hql_cc_sunshade_open);
            case SUNSHADE_CLOSE:
                return Str.get(R.string.hql_cc_sunshade_close);
            case SEAT_HEAT: {
                String who = Str.get(seatDriver ? R.string.hql_cc_seat_driver : R.string.hql_cc_seat_passenger);
                String lvl = seatLevel == 0 ? Str.get(R.string.hql_cc_seat_off) : String.valueOf(seatLevel);
                return Str.get(R.string.hql_cc_seat_heat_label, who, lvl);
            }
            case SEAT_VENT: {
                String who = Str.get(seatDriver ? R.string.hql_cc_seat_driver : R.string.hql_cc_seat_passenger);
                String lvl = seatLevel == 0 ? Str.get(R.string.hql_cc_seat_off) : String.valueOf(seatLevel);
                return Str.get(R.string.hql_cc_seat_vent_label, who, lvl);
            }
            case STEERING_HEAT_ON:
                return Str.get(R.string.hql_cc_wheel_on);
            case STEERING_HEAT_OFF:
                return Str.get(R.string.hql_cc_wheel_off);
            case MIRROR_HEAT_ON:
                return Str.get(R.string.hql_cc_mirror_on);
            case MIRROR_HEAT_OFF:
                return Str.get(R.string.hql_cc_mirror_off);
            case PREPARE_CAR:
                return Str.get(R.string.hql_cc_prepare_label, tempC);
            case SEND_DESTINATION:
                return Str.get(R.string.hql_cc_dest_label, destName);
            default:
                return Str.get(mode == Mode.COLD ? R.string.hql_cc_climate_cold : mode == Mode.HEAT ? R.string.hql_cc_climate_heat
                        : R.string.hql_cc_climate_on, tempC);
        }
    }

    @Override
    public String toString() {
        return kind == Kind.CLIMATE_ON ? "CLIMATE_ON " + mode + " " + tempC + " °C" : kind.name();
    }

    static CarCommand fromButton(String name) {
        if (name == null) return null;
        switch (name) {
            case "lock":
                return new CarCommand(Kind.LOCK);
            case "unlock":
                return new CarCommand(Kind.UNLOCK);
            case "trunk":
                return new CarCommand(Kind.TRUNK_OPEN);
            case "climate":
                return new CarCommand(Kind.CLIMATE_ON);
            case "find":
                return new CarCommand(Kind.FIND);
            case "cable":
                return new CarCommand(Kind.CABLE_UNLOCK);
            case "windows":
                return new CarCommand(Kind.WINDOWS_CLOSE);
            case "sunshade":
                return new CarCommand(Kind.SUNSHADE_OPEN);
            case "comfort":
                return seat(true, true, 2);
            case "prepare":
                return prepare(TEMP_DEFAULT, Mode.AUTO);
            default:
                return null;
        }
    }

    private static final Pattern NUMBER = Pattern.compile("\\b(\\d{2})\\b");

    static CarCommand parse(String spoken) {
        return parse(spoken, TEMP_DEFAULT, Mode.AUTO);
    }

    static CarCommand parse(String spoken, int defTemp, Mode defMode) {
        if (spoken == null) return null;
        String t = Normalizer.normalize(spoken.toLowerCase(Locale.ROOT), Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        t = " " + t.replaceAll("[^a-z0-9 ]", " ").replaceAll("\\s+", " ").trim() + " ";
        boolean close = has(t, " cierra", " cerrar", " cierre", " bloquea", " fecha", " fechar", " tranca", " trancar", " close", " lock ");
        boolean off = has(t, " apaga", " apagar", " quita", " para el", " parar", " desconecta", " desliga", " desligar", " off ", " stop ");
        if (has(t, " cable", " cabo", " conector", " manguera", " charging plug", " charge plug")
                && has(t, " desbloque", " suelta", " soltar", " libera", " libert", " quita", " unlock", " release")) {
            return new CarCommand(Kind.CABLE_UNLOCK);
        }
        if (has(t, " maleter", " porton", " mala ", " bagageir", " trunk", " boot ", " tailgate")) {
            return new CarCommand(close ? Kind.TRUNK_CLOSE : Kind.TRUNK_OPEN);
        }
        if (has(t, " ventana", " ventanilla", " vidro", " janela", " window")) {
            if (close) return new CarCommand(Kind.WINDOWS_CLOSE);
            if (has(t, " ventila", " entreabr", " pouco", " crack", " vent ")) return new CarCommand(Kind.WINDOWS_VENT);
            return new CarCommand(Kind.WINDOWS_OPEN);
        }
        if (has(t, " cortin", " tejadilho", " teto", " techo", " sunshade", " shade")) {
            return new CarCommand(close ? Kind.SUNSHADE_CLOSE : Kind.SUNSHADE_OPEN);
        }
        if (has(t, " volante", " steering")) {
            return new CarCommand(off || close ? Kind.STEERING_HEAT_OFF : Kind.STEERING_HEAT_ON);
        }
        if (has(t, " prepara", " preparar", " prepare")) {
            boolean winter = has(t, " inverno", " invierno", " calor", " quente", " winter", " warm", " heat");
            boolean summer = has(t, " verao", " verano", " frio", " fresco", " summer", " cool", " cold");
            return prepare(winter ? 23 : summer ? 20 : defTemp, winter ? Mode.HEAT : summer ? Mode.COLD : Mode.AUTO);
        }
        if (has(t, " desempan", " desempen", " desembac", " luna", " parabrisas", " defrost", " windshield")) {
            return off ? new CarCommand(Kind.CLIMATE_OFF) : new CarCommand(Kind.DEFROST);
        }
        boolean warm = has(t, " calienta", " calentar", " calefac", " calor", " aquece", " aquecer", " quente", " warm", " heat");
        boolean cool = has(t, " enfria", " enfriar", " refresca", " arrefec", " frio", " fresco", " cool", " cold");
        boolean auto = has(t, " automatic", " auto ");
        if (warm || cool || auto || has(t, " clima", " aire", " ar condicionado", " temperatura", " grados", " graus", " climate", " air ", " ac ")) {
            if (off || close) return new CarCommand(Kind.CLIMATE_OFF);
            Matcher m = NUMBER.matcher(t);
            Mode mode = warm ? Mode.HEAT : cool ? Mode.COLD : auto ? Mode.AUTO : defMode;
            return new CarCommand(Kind.CLIMATE_ON, m.find() ? Integer.parseInt(m.group(1)) : defTemp, mode);
        }
        if (has(t, " localiza", " donde esta", " onde esta", " encuentra", " encontra", " busca", " pita", " pite", " pitar", " apita", " buzina", " claxon", " bocina", " find", " where ")) {
            return new CarCommand(Kind.FIND);
        }
        if (close) return new CarCommand(Kind.LOCK);
        if (has(t, " abre", " abrir", " destranca", " desbloquea", " unlock", " open")) return new CarCommand(Kind.UNLOCK);
        return null;
    }

    private static boolean has(String t, String... words) {
        for (String w : words) if (t.contains(w)) return true;
        return false;
    }
}
