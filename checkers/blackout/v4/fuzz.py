"""Plausible-looking, randomized fixtures for checker requests.

The checker's behaviour is unchanged — it still stores and reads back the same
documents and asserts the same invariants. Only the literal strings it sends
(e-mail addresses, display names, organisation/district names, asset
designations and the filler text that wraps the flag) are varied, so the
traffic no longer carries a stable, greppable fingerprint (fixed prefixes such
as ``operator-``, ``@example.test``, ``QF-``, ``Запись осмотра `` and similar).
"""

import secrets
import string

_LOWER = string.ascii_lowercase + string.digits


def _pick(pool):
    return secrets.choice(pool)


def token(length=12):
    """Short random alphanumeric token used to guarantee uniqueness."""
    return "".join(secrets.choice(_LOWER) for _ in range(length))


# ---------------------------------------------------------------------------
# Identity
# ---------------------------------------------------------------------------

EMAIL_LOCALS = (
    "ivan", "petr", "sergey", "dmitry", "nikolay", "mikhail", "pavel", "andrey",
    "alexey", "victor", "anna", "elena", "olga", "maria", "tatyana", "natalia",
    "ekaterina", "yulia", "sasha", "konstantin",
)

# The service treats `@example.test` as a reserved, pre-verified test domain and
# only lets such (or e-mail-verified) addresses be invited into an organization,
# so the domain must stay fixed; only the local part is randomized.
EMAIL_DOMAIN = "example.test"

GIVEN_NAMES = (
    "Алексей", "Иван", "Пётр", "Сергей", "Дмитрий", "Николай", "Михаил",
    "Павел", "Андрей", "Виктор", "Анна", "Елена", "Ольга", "Мария",
    "Татьяна", "Наталья",
)

FAMILY_NAMES = (
    "Смирнов", "Иванов", "Кузнецов", "Попов", "Соколов", "Лебедев", "Козлов",
    "Новиков", "Морозов", "Петров", "Волков", "Соловьёв", "Васильев", "Зайцев",
)

ORG_LEAD = (
    "Северные", "Южные", "Западные", "Восточные", "Центральные", "Городские",
    "Областные", "Магистральные", "Районные", "Региональные", "Приволжские",
    "Уральские",
)

ORG_KIND = (
    "электрические сети", "энергосети", "сетевые компании", "электросети",
    "распределительные сети", "магистральные сети",
)

DISTRICT_LEAD = (
    "Прибрежный", "Заречный", "Северный", "Южный", "Лесной", "Степной",
    "Центральный", "Восточный", "Западный", "Промышленный", "Нагорный",
    "Озёрный",
)

DISTRICT_KIND = (
    "район", "участок", "квартал", "сектор", "округ", "массив",
)

ASSET_PREFIX = (
    "ВРУ", "РП", "ТП", "КТП", "ЯКНО", "КРУ", "ШР", "ВЛ", "КЛ", "ПС",
)


def email():
    return f"{_pick(EMAIL_LOCALS)}.{token()}@" + EMAIL_DOMAIN


def person_name():
    return f"{_pick(GIVEN_NAMES)} {_pick(FAMILY_NAMES)}"


def organization_name():
    name = f"{_pick(ORG_LEAD)} {_pick(ORG_KIND)}"
    if secrets.randbelow(2):
        name += f" №{secrets.randbelow(90) + 1}"
    return name


def district_name():
    name = f"{_pick(DISTRICT_LEAD)} {_pick(DISTRICT_KIND)}"
    if secrets.randbelow(2):
        name += f" {secrets.randbelow(90) + 1}"
    return name


def asset_designation():
    return f"{_pick(ASSET_PREFIX)}-{secrets.randbelow(900) + 1}"


# ---------------------------------------------------------------------------
# Payload filler
# ---------------------------------------------------------------------------

PHRASES = (
    "Плановый осмотр", "Контрольная проверка", "Внеочередной обход",
    "Замена муфты", "Ремонт фидера", "Проверка изоляции",
    "Осмотр оборудования", "Регламентные работы", "Устранение дефекта",
    "Проверка заземления", "Восстановление питания", "Типовой ремонт",
    "Обслуживание линии", "Проверка состояния",
)

SENTENCES = (
    "Осмотр выполнен в полном объёме.",
    "Замечаний по состоянию оборудования не выявлено.",
    "Показания приборов зафиксированы в журнале.",
    "Оборудование передано дежурному персоналу.",
    "Нарушений правил безопасности не обнаружено.",
    "Работы выполнены в соответствии с планом.",
    "Состояние изоляции в пределах нормы.",
    "Доступ к месту работ обеспечен.",
)

RESTRICTIONS = (
    "Проверить заземление перед работами.",
    "Работать только по наряду-допуску.",
    "Убедиться в отсутствии напряжения.",
    "Использовать диэлектрические перчатки и коврики.",
    "Проверить исправность блокировок до начала работ.",
    "Оградить место производства работ.",
)


def phrase():
    return _pick(PHRASES)


def sentence():
    return _pick(SENTENCES)


def restriction():
    return _pick(RESTRICTIONS)


def marker():
    """Short, unique probe value used for document round-trips."""
    return f"{_pick(SENTENCES)} #{secrets.randbelow(10 ** 6):06d}"


def wrap():
    """Return (prefix, suffix) of filler text surrounding the flag."""
    prefix = " · ".join(sentence() for _ in range(secrets.randbelow(3) + 2))
    suffix = " · ".join(sentence() for _ in range(secrets.randbelow(3) + 1))
    return prefix + " — ", " — " + suffix


def title():
    return f"{_pick(PHRASES)} #{secrets.randbelow(10 ** 4):04d}"


def filename(ext="txt"):
    return _pick(("inspection", "report", "check", "act", "journal", "note")) + "." + ext


def source_id():
    return token(16)
