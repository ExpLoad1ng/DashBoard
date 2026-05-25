#!/usr/bin/env python3
"""Simulate campus energy sensor data and write raw readings to MySQL.

The script is intentionally a raw data source: it writes noisy values, missing
values, spikes and offline flags. Spring Boot is responsible for cleaning and
detecting actual device problems from these raw readings.
"""

from __future__ import annotations

import argparse
import math
import os
import random
import re
import sys
import time
from dataclasses import dataclass
from datetime import datetime, timedelta
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
# 优先加载项目内 .pydeps，方便在没有全局安装依赖的机器上直接运行脚本。
sys.path.insert(0, str(ROOT / ".pydeps"))

try:
    import pymysql
except ModuleNotFoundError as exc:
    raise SystemExit(
        "Missing dependency: pymysql. Install it with "
        "`python -m pip install -r backend/requirements.txt --target backend/.pydeps`."
    ) from exc


IDENTIFIER_RE = re.compile(r"^[A-Za-z0-9_]+$")


@dataclass(frozen=True)
class Building:
    id: str
    name: str
    area: str
    category: str
    svg_id: str
    label_x: float
    label_y: float
    base_electricity: float
    base_water: float
    device_total: int


BUILDINGS = [
    # 楼栋配置需要与后端 BuildingProfile 保持一致，保证模拟数据和 SVG 地图能正确关联。
    Building("D01", "南1宿舍", "南苑宿舍区", "学生宿舍", "svg_21", 0.473, 0.706, 15.2, 2.4, 30),
    Building("D02", "南2宿舍", "南苑宿舍区", "学生宿舍", "svg_20", 0.474, 0.750, 15.5, 2.5, 30),
    Building("D03", "南3宿舍", "南苑宿舍区", "学生宿舍", "svg_19", 0.474, 0.792, 15.8, 2.6, 31),
    Building("D04", "南4宿舍", "南苑宿舍区", "学生宿舍", "svg_18", 0.474, 0.837, 16.1, 2.7, 31),
    Building("D05", "南5宿舍", "南苑宿舍区", "学生宿舍", "svg_17", 0.474, 0.881, 16.3, 2.7, 32),
    Building("D06", "南6宿舍", "南苑宿舍区", "学生宿舍", "svg_16", 0.474, 0.927, 16.6, 2.8, 32),
    Building("D07", "南7宿舍", "南苑宿舍区", "学生宿舍", "svg_32", 0.587, 0.473, 15.6, 2.4, 29),
    Building("D08", "南8宿舍", "南苑宿舍区", "学生宿舍", "svg_33", 0.585, 0.427, 15.4, 2.3, 29),
    Building("D09", "南9宿舍", "南苑宿舍区", "学生宿舍", "svg_34", 0.585, 0.383, 15.1, 2.3, 28),
    Building("D10", "南10宿舍", "南苑宿舍区", "学生宿舍", "svg_15", 0.393, 0.973, 16.8, 2.8, 33),
    Building("D11", "南11宿舍", "南苑宿舍区", "学生宿舍", "svg_14", 0.317, 0.973, 16.5, 2.7, 33),
    Building("D12", "南12宿舍", "南苑宿舍区", "学生宿舍", "svg_1", 0.211, 0.973, 16.2, 2.6, 32),
    Building("B01", "图书馆", "核心教学区", "公共服务", "svg_39", 0.060, 0.231, 12.8, 1.8, 48),
    Building("B02", "行政楼", "核心教学区", "管理办公", "svg_38", 0.184, 0.343, 8.6, 1.1, 36),
    Building("B03", "训练中心", "南区", "体育场馆", "svg_24", 0.262, 0.829, 10.5, 1.2, 28),
    Building("B04", "8-11号教学楼", "南区", "教学楼宇", "svg_28", 0.312, 0.650, 18.2, 2.2, 64),
    Building("B05", "3号教学楼", "中区", "教学楼宇", "svg_30", 0.350, 0.450, 11.9, 1.4, 44),
    Building("B06", "4号教学楼", "中区", "教学楼宇", "svg_29", 0.350, 0.548, 12.6, 1.5, 46),
    Building("B07", "2号实验楼", "中区", "实验科研", "svg_35", 0.337, 0.306, 15.4, 1.8, 52),
    Building("B08", "南苑餐厅", "生活服务区", "后勤保障", "svg_27", 0.463, 0.579, 9.2, 2.6, 31),
    Building("B09", "新苑餐厅", "生活服务区", "后勤保障", "svg_69", 0.586, 0.521, 10.1, 2.9, 33),
    Building("B10", "商务中心", "东区", "综合服务", "svg_25", 0.463, 0.639, 11.8, 1.7, 41),
    Building("B11", "2号组团楼", "东区", "综合服务", "svg_31", 0.460, 0.418, 9.8, 1.2, 34),
    Building("B12", "3号组团楼", "东区", "综合服务", "svg_36", 0.456, 0.231, 10.9, 1.3, 38),
    Building("B13", "教师公寓", "东区", "生活服务", "svg_37", 0.581, 0.200, 13.4, 1.7, 36),
]


DEVICE_TYPES = ["智能电表", "采集终端", "照明回路", "空调主机", "配电柜", "水泵", "风机盘管"]


def stable_offset(value: str) -> int:
    """Avoid Python's randomized hash so device catalogs stay stable per run."""
    return sum(ord(char) for char in value)


def require_identifier(value: str, label: str) -> str:
    """Validate database identifiers before interpolating them into DDL SQL."""
    if not IDENTIFIER_RE.match(value):
        raise SystemExit(f"Invalid {label}: {value!r}. Use letters, digits and underscores only.")
    return value


def connect(args: argparse.Namespace):
    """Connect to MySQL and create/use the target database."""
    database = require_identifier(args.database, "database")
    conn = pymysql.connect(
        host=args.host,
        port=args.port,
        user=args.user,
        password=args.password,
        charset="utf8mb4",
        autocommit=False,
        connect_timeout=10,
    )
    with conn.cursor() as cursor:
        cursor.execute(
            f"CREATE DATABASE IF NOT EXISTS `{database}` "
            "CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci"
        )
        cursor.execute(f"USE `{database}`")
    conn.commit()
    return conn


def execute_statements(conn, statements: list[str]) -> None:
    with conn.cursor() as cursor:
        for statement in statements:
            cursor.execute(statement)
    conn.commit()


def init_schema(conn) -> None:
    # Python 数据源只写 raw_sensor_readings；cleaned_sensor_readings 由后端清洗任务维护。
    execute_statements(
        conn,
        [
            """
            CREATE TABLE IF NOT EXISTS buildings (
              id VARCHAR(32) PRIMARY KEY,
              name VARCHAR(100) NOT NULL,
              area VARCHAR(100) NOT NULL,
              category VARCHAR(100) NOT NULL,
              svg_id VARCHAR(32) NOT NULL,
              label_x DOUBLE NOT NULL,
              label_y DOUBLE NOT NULL,
              base_electricity DOUBLE NOT NULL,
              base_water DOUBLE NOT NULL,
              device_total INT NOT NULL
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
            """,
            """
            CREATE TABLE IF NOT EXISTS devices (
              id VARCHAR(64) PRIMARY KEY,
              building_id VARCHAR(32) NOT NULL,
              name VARCHAR(160) NOT NULL,
              type VARCHAR(80) NOT NULL,
              rated_power DOUBLE NOT NULL,
              INDEX idx_devices_building (building_id)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
            """,
            """
            CREATE TABLE IF NOT EXISTS raw_sensor_readings (
              id BIGINT PRIMARY KEY AUTO_INCREMENT,
              sample_time DATETIME NOT NULL,
              building_id VARCHAR(32) NOT NULL,
              device_id VARCHAR(64) NOT NULL,
              electricity_kwh DOUBLE,
              water_ton DOUBLE,
              voltage DOUBLE,
              temperature_c DOUBLE,
              power_factor DOUBLE,
              online_status TINYINT NOT NULL,
              source_status VARCHAR(64) NOT NULL,
              created_at DATETIME NOT NULL,
              INDEX idx_raw_sample (sample_time),
              INDEX idx_raw_device (device_id, id)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
            """,
            """
            CREATE TABLE IF NOT EXISTS cleaned_sensor_readings (
              raw_id BIGINT PRIMARY KEY,
              sample_time DATETIME NOT NULL,
              building_id VARCHAR(32) NOT NULL,
              device_id VARCHAR(64) NOT NULL,
              electricity_kwh DOUBLE NOT NULL,
              water_ton DOUBLE NOT NULL,
              voltage DOUBLE NOT NULL,
              temperature_c DOUBLE NOT NULL,
              power_factor DOUBLE NOT NULL,
              online_status TINYINT NOT NULL,
              cleaning_action VARCHAR(255) NOT NULL,
              detected_issue VARCHAR(64) NOT NULL,
              cleaned_at DATETIME NOT NULL,
              INDEX idx_clean_sample (sample_time),
              INDEX idx_clean_building (building_id),
              INDEX idx_clean_device (device_id, raw_id)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
            """,
        ],
    )


def seed_catalog(conn) -> None:
    # 重复启动脚本时会同步楼栋和设备目录，不会重复插入资产数据。
    with conn.cursor() as cursor:
        cursor.executemany(
            """
            INSERT INTO buildings (
              id, name, area, category, svg_id, label_x, label_y,
              base_electricity, base_water, device_total
            )
            VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s, %s)
            ON DUPLICATE KEY UPDATE
              name=VALUES(name),
              area=VALUES(area),
              category=VALUES(category),
              svg_id=VALUES(svg_id),
              label_x=VALUES(label_x),
              label_y=VALUES(label_y),
              base_electricity=VALUES(base_electricity),
              base_water=VALUES(base_water),
              device_total=VALUES(device_total)
            """,
            [
                (
                    b.id,
                    b.name,
                    b.area,
                    b.category,
                    b.svg_id,
                    b.label_x,
                    b.label_y,
                    b.base_electricity,
                    b.base_water,
                    b.device_total,
                )
                for b in BUILDINGS
            ],
        )

        devices = []
        for building in BUILDINGS:
            for index in range(1, building.device_total + 1):
                device_type = DEVICE_TYPES[(index + stable_offset(building.id)) % len(DEVICE_TYPES)]
                devices.append(
                    (
                        f"{building.id}-DEV-{index:03d}",
                        building.id,
                        f"{building.name}-{device_type}{index:02d}",
                        device_type,
                        round(0.8 + (index % 7) * 0.18, 2),
                    )
                )

        cursor.executemany(
            """
            INSERT INTO devices (id, building_id, name, type, rated_power)
            VALUES (%s, %s, %s, %s, %s)
            ON DUPLICATE KEY UPDATE
              building_id=VALUES(building_id),
              name=VALUES(name),
              type=VALUES(type),
              rated_power=VALUES(rated_power)
            """,
            devices,
        )
    conn.commit()


def inject_bad_value(value: float, bad_rate: float) -> tuple[float | None, str]:
    """Inject missing, negative and spike values to test backend cleaning rules."""
    # 任务书要求系统能够接收模拟传感器实时数据，并验证后端的数据预处理能力。
    # 因此这里不是单纯生成“干净数据”，而是按 bad_rate 人为注入三类典型坏值：
    # 1. MISSING：传感器缺失上报，字段写入 None；
    # 2. NEGATIVE：能耗采集出现负数，模拟采集设备或接口异常；
    # 3. SPIKE：瞬时尖峰值，模拟传感器抖动或异常负荷。
    # 后端 CampusEnergyService 会根据这些 source_status 和数值特征完成清洗、回填和告警判断。
    roll = random.random()
    if roll > bad_rate:
        return round(value, 3), "NORMAL"
    if roll < bad_rate * 0.28:
        return None, "MISSING"
    if roll < bad_rate * 0.56:
        return round(-abs(value), 3), "NEGATIVE"
    return round(value * random.uniform(3.0, 6.0), 3), "SPIKE"


def generate_once(conn, bad_rate: float, sample_at: datetime | None = None) -> int:
    """Generate one timestamp worth of raw readings for every device."""
    # 每调用一次 generate_once，就生成“同一采样时刻”的全校设备原始读数。
    # 该函数对应任务书中的“数据采集层”：楼栋作为业务对象，设备作为采集点，
    # 生成后的数据统一写入 raw_sensor_readings，后端只从 raw 表取数，不直接依赖前端。
    now = sample_at or datetime.now()
    sample_time = now.strftime("%Y-%m-%d %H:%M:%S")
    created_at = datetime.now().strftime("%Y-%m-%d %H:%M:%S")
    rows = []

    with conn.cursor() as cursor:
        for building in BUILDINGS:
            # 日内负荷曲线让趋势图更像真实校园场景，宿舍晚间额外抬升。
            # daily_factor 和 evening_boost 用来让趋势图形成可观察变化：
            # 教学楼、宿舍、食堂等楼栋不会长期保持同一个固定数值，
            # 前端 ECharts 趋势图也因此能展示真实感更强的波动曲线。
            hour = now.hour + now.minute / 60
            daily_factor = 0.92 + 0.16 * math.sin((hour - 7) / 24 * math.tau)
            evening_boost = 1.12 if building.category == "学生宿舍" and 18 <= now.hour <= 23 else 1.0
            electricity_total = building.base_electricity * daily_factor * evening_boost * random.uniform(0.90, 1.10)
            water_total = building.base_water * random.uniform(0.88, 1.12)

            cursor.execute(
                "SELECT id, type FROM devices WHERE building_id = %s ORDER BY id",
                (building.id,),
            )
            devices = cursor.fetchall()

            for index, (device_id, device_type) in enumerate(devices, 1):
                # 这里模拟的是传感器原始状态，真正的异常判断由 Spring Boot 清洗后完成。
                # Python 只负责“产生原始现象”：离线、电压波动、温升、功率因数偏低等。
                # 是否构成告警、如何分级、如何展示，统一交给 Java 后端处理，
                # 这样可以保证数据源层和业务判断层职责分离。
                offline = random.random() < 0.025
                device_weight = 0.65 + (index % 9) * 0.08
                electricity = electricity_total * device_weight / max(1, len(devices))
                water = water_total * (1.4 if device_type == "水泵" else 0.75) / max(1, len(devices))
                voltage = random.gauss(220, 4.5)
                temperature = random.gauss(24.5, 2.2)
                power_factor = random.uniform(0.82, 0.98)
                source_status = "NORMAL"

                if random.random() < 0.018:
                    electricity *= random.uniform(1.75, 2.25)
                    source_status = "LOAD_ABNORMAL"
                if random.random() < 0.025:
                    voltage = random.choice([188.0, 246.0, 252.0])
                    source_status = "VOLTAGE_ABNORMAL"
                if random.random() < 0.025:
                    temperature = random.uniform(32.0, 38.0)
                    source_status = "TEMP_ABNORMAL"
                if random.random() < 0.02:
                    power_factor = random.uniform(0.55, 0.72)
                    source_status = "POWER_FACTOR_LOW"

                electricity, electricity_status = inject_bad_value(electricity, bad_rate)
                water, water_status = inject_bad_value(water, bad_rate * 0.55)
                if electricity_status != "NORMAL":
                    source_status = electricity_status
                elif water_status != "NORMAL":
                    source_status = water_status

                if offline:
                    electricity = None
                    water = None
                    voltage = 0.0
                    power_factor = 0.0
                    source_status = "OFFLINE"

                rows.append(
                    (
                        sample_time,
                        building.id,
                        device_id,
                        electricity,
                        water,
                        round(voltage, 2) if voltage is not None else None,
                        round(temperature, 2) if temperature is not None else None,
                        round(power_factor, 3) if power_factor is not None else None,
                        0 if offline else 1,
                        source_status,
                        created_at,
                    )
                )

        cursor.executemany(
            """
            INSERT INTO raw_sensor_readings (
              sample_time, building_id, device_id, electricity_kwh, water_ton,
              voltage, temperature_c, power_factor, online_status, source_status, created_at
            )
            VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s)
            """,
            rows,
        )
    conn.commit()
    return len(rows)


def sample_exists(conn, sample_time: str) -> bool:
    with conn.cursor() as cursor:
        cursor.execute(
            "SELECT 1 FROM raw_sensor_readings WHERE sample_time = %s LIMIT 1",
            (sample_time,),
        )
        return cursor.fetchone() is not None


def sample_count(conn) -> int:
    with conn.cursor() as cursor:
        cursor.execute("SELECT COUNT(DISTINCT sample_time) FROM raw_sensor_readings")
        return cursor.fetchone()[0]


def seed_history(conn, bad_rate: float, minutes: int, step_seconds: int) -> int:
    # 新库第一次启动时补一段历史采样，避免前端趋势图只有一个点。
    if minutes <= 0 or step_seconds <= 0:
        return 0

    target_points = max(1, int(minutes * 60 / step_seconds))
    if sample_count(conn) >= min(target_points, 12):
        return 0

    inserted = 0
    end = datetime.now() - timedelta(seconds=step_seconds)
    start = end - timedelta(seconds=step_seconds * (target_points - 1))

    for index in range(target_points):
        sample_at = start + timedelta(seconds=step_seconds * index)
        sample_time = sample_at.strftime("%Y-%m-%d %H:%M:%S")
        if sample_exists(conn, sample_time):
            continue
        inserted += generate_once(conn, bad_rate, sample_at)

    return inserted


def prune_old_rows(conn, keep: int) -> None:
    # 控制演示环境数据库体积，同时删除已经失去 raw 来源的清洗结果。
    if keep <= 0:
        return

    with conn.cursor() as cursor:
        cursor.execute("SELECT COUNT(*) FROM raw_sensor_readings")
        raw_count = cursor.fetchone()[0]
        if raw_count > keep:
            cursor.execute(
                """
                DELETE FROM raw_sensor_readings
                WHERE id NOT IN (
                  SELECT id FROM (
                    SELECT id FROM raw_sensor_readings ORDER BY id DESC LIMIT %s
                  ) AS keep_rows
                )
                """,
                (keep,),
            )
        cursor.execute(
            """
            DELETE c
            FROM cleaned_sensor_readings c
            LEFT JOIN raw_sensor_readings r ON r.id = c.raw_id
            WHERE r.id IS NULL
            """
        )
    conn.commit()


def main() -> None:
    # 脚本入口支持两种运行方式：
    # --once 用于调试连通性，只生成一批原始数据；
    # 默认持续模式会按 interval 周期写入 MySQL，模拟真实传感器持续上报。
    # --history-minutes 会在新库中回填一段历史采样，避免大屏刚启动时趋势图只有一个点。
    parser = argparse.ArgumentParser(description="Campus energy raw data simulator")
    parser.add_argument("--host", default=os.getenv("MYSQL_HOST", "127.0.0.1"), help="MySQL host")
    parser.add_argument("--port", type=int, default=int(os.getenv("MYSQL_PORT", "3306")), help="MySQL port")
    parser.add_argument("--user", default=os.getenv("MYSQL_USER", "root"), help="MySQL user")
    parser.add_argument("--password", default=os.getenv("MYSQL_PASSWORD", "030806"), help="MySQL password")
    parser.add_argument("--database", "--db", default=os.getenv("MYSQL_DATABASE", "campus_energy"), help="MySQL database")
    parser.add_argument("--interval", type=float, default=2.0, help="Seconds between batches")
    parser.add_argument("--bad-rate", type=float, default=0.035, help="Bad value injection rate")
    parser.add_argument("--keep", type=int, default=50000, help="Rows to keep in raw table")
    parser.add_argument("--history-minutes", type=int, default=30, help="Backfill recent history when the database is new")
    parser.add_argument("--history-step-seconds", type=int, default=60, help="Seconds between backfilled history samples")
    parser.add_argument("--no-history", action="store_true", help="Do not backfill history before live generation")
    parser.add_argument("--once", action="store_true", help="Generate one batch and exit")
    args = parser.parse_args()

    conn = connect(args)
    init_schema(conn)
    seed_catalog(conn)
    if not args.no_history:
        history_count = seed_history(conn, args.bad_rate, args.history_minutes, args.history_step_seconds)
        if history_count:
            prune_old_rows(conn, args.keep)
            print(f"{datetime.now():%H:%M:%S} backfilled {history_count} historical raw readings", flush=True)

    while True:
        # 持续模式必须保持终端运行；--once 只生成一批，适合调试连通性。
        count = generate_once(conn, args.bad_rate)
        prune_old_rows(conn, args.keep)
        target = f"{args.host}:{args.port}/{args.database}"
        print(f"{datetime.now():%H:%M:%S} wrote {count} raw readings to MySQL {target}", flush=True)
        if args.once:
            break
        time.sleep(args.interval)


if __name__ == "__main__":
    main()
