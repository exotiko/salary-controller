# Spec Delta

## MODIFIED Requirements

### Requirement: Keep daily data local and preserve legacy records
Daily schedule, payment, and receipt data SHALL be stored locally and may sync only with the user-configured paired LAN server on the trusted Wi-Fi. Upgrading an existing database SHALL preserve monthly profiles, installments, reminders, and receipts.

#### Scenario: Upgrade existing database
- **WHEN** an existing monthly database with data opens after the schema migration
- **THEN** all existing monthly data and receipts remain intact and daily tables are available

#### Scenario: Daily changes while away from trusted Wi-Fi
- **WHEN** the user adds, reschedules, pays, or attaches receipts to daily work while offline or not connected to the trusted Wi-Fi
- **THEN** the changes remain stored locally and queued for sync without contacting any server

#### Scenario: Daily data syncs only with the paired local server
- **WHEN** the phone syncs daily schedule, payment, or receipt data on the trusted Wi-Fi with a paired LAN server
- **THEN** the data is exchanged only with that configured local server and is not sent to the internet, a public server, or a cloud service

#### Scenario: Daily data converges with a paired phone
- **WHEN** one paired phone changes daily days, payments, absences, or receipts and both phones complete a sync
- **THEN** the other phone shows the same resulting daily records under the shared conflict rules
