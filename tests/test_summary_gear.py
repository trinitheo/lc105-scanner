from lc105 import summary


def test_in_gear_ratio_from_gps_speed():
    rows = [{"elapsed_s": float(i), "rpm": 2100.0, "gps_kmh": 49.5, "speed_kmh": 0.0,
             "coolant_c": 85.0, "volts": 14.1, "fuel_lph_est": 2.0, "map_kpa": 30.0,
             "throttle_pct": 20.0, "load_pct": 30.0, "iat_c": 36.0} for i in range(20)]
    s = summary.summarise(rows)
    assert s["rpm_per_kmh_median"] == 42.4
    assert s["rpm_per_kmh_rows"] == 20
