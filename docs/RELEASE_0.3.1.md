# Release 0.3.1 — Data Reliability

## Почему появился этот релиз

Во второй реальной поездке Ford Fiesta 2007 1.6 Duratec первый `0100` ушёл в timeout во время AUTO protocol search. Из-за этого старая версия не считала VIN/DTC/freeze frame, однако UI мог выглядеть так, будто Check Engine выключен и ошибок нет. Одновременно неподдерживаемые `0110`, `012F`, `0142` возвращали `CAN ERROR` сотни раз и несправедливо снижали рейтинг дешёвой ELM327.

## Исправлено

1. `0100` теперь ждёт до 12 секунд и имеет retry.
2. Quick Scan больше не является цепочкой «одна ошибка = весь scan отменён».
3. `0 DTC` и `DTC не считаны` теперь разные состояния.
4. Confirmed, pending и permanent DTC имеют независимый статус чтения.
5. VIN/MIL/freeze frame/supported PID также имеют статус качества чтения.
6. После определения, что PID не поддерживается, он больше не опрашивается в каждом цикле.
7. `CAN ERROR`/`NO DATA` при probing неизвестного PID не увеличивают `invalidResponses`.
8. Adapter score теперь отражает связь, а не количество функций автомобиля.
9. После остановки поездки выполняется повторное чтение DTC.
10. После guided test выполняется повторное чтение DTC.
11. Добавлена ручная кнопка «Повторно считать DTC».
12. Экспорт получил `data-quality.json` и read statuses внутри `dtc.json`/`engine-status.json`.
13. ИИ получает предупреждение: `FAILED` и `NOT_READ` нельзя интерпретировать как ноль.
14. Локальные правила обнаруживают warmed OPEN LOOP и профиль LTFT idle vs mid RPM.
15. Во время Bluetooth-записи включается foreground service и partial wake lock.

## Регрессии, которые проверяются

- `41 01 82 27 21 21` -> MIL ON, confirmed count 2.
- `43 02 00 30 03 01 00` -> `P0030`, `P0301`.
- `42 02 00 03 01 ...` -> freeze trigger `P0301`.
- `CAN ERROR` для `0110` -> unsupported PID, а не malformed adapter response.
- warmed samples с fuel-system code `0x01` без closed loop -> локальное finding «Прогретый двигатель остаётся в OPEN LOOP».

## Что намеренно не добавлялось

- подписка/Google Play Billing;
- backend;
- профессиональные VCI;
- активные тесты/адаптации;
- автоматическое удаление DTC.

Сначала должны стать надёжными входные данные.
