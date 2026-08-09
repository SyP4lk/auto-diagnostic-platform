# Release 0.3.0-platform-alpha

## Главное

Версия переводит MVP от «приложения под ELM327» к платформенной архитектуре, где ELM — один из источников данных.

### Добавлено

- `AdapterCapabilityResolver` — оценивает качество связи и доступные функции;
- уровни диагностического покрытия: Basic / Standard / Extended / Professional;
- capability matrix для DTC, VIN, freeze frame, live data, fuel trims, O2, будущих ECU/active tests/coding;
- `LocalDiagnosticEngine` — локальные предварительные findings до обращения к ИИ;
- режим ИИ **Владелец**;
- режим ИИ **Специалист**;
- локальные findings и оценка адаптера передаются ИИ как контекст;
- `platform-assessment.json` в диагностическом ZIP;
- `AiDiagnosticProvider` — абстракция для будущего backend вместо прямого xAI;
- `EntitlementProvider` / `ProductFeature` — точка расширения для будущей подписки;
- `ProfessionalDiagnosticConnector` и нормализованные ECU/network snapshots для будущих профессиональных SDK.

### Пока не реализовано

- Google Play Billing;
- аккаунты/облачная история;
- собственный backend;
- BLE/Wi-Fi ELM;
- конкретные Launch/Autel/J2534/прочие профессиональные SDK;
- чтение ABS/SRS/BCM/TCM через manufacturer-specific протоколы;
- активные тесты, адаптации, кодирование.

Это намеренные границы alpha, а не обещание поддержки неизвестного профессионального железа.
