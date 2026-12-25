# dvara-pii-detection

This module provides DVARA's built-in pattern and checksum PII detection. It can find common
identifiers in text and return them with a label and confidence.

## Classes

| Class | What it does |
| --- | --- |
| `PiiPatternRegistry` | Compiles the built-in regex patterns and merges workspace-specific custom patterns at scan time. |
| `RegexPiiDetector` | Finds regex matches and rejects matches that fail a checksum or fixed-format check. |
| `PiiProperties` | Binds PII settings from `dvara.llm-gateway.pii`. |
| `PiiProvider` | Names the supported provider values: `regex` and `presidio`. |

## Entity types

`PiiPatternRegistry` uses these entity types:

- `EMAIL`
- `PHONE_NUMBER`
- `SSN`
- `CREDIT_CARD`
- `DATE_OF_BIRTH`
- `IP_ADDRESS`
- `PASSPORT_NUMBER`
- `DRIVERS_LICENSE`
- `IBAN`
- `MEDICAL_RECORD_NUMBER`
- `DEA_NUMBER`
- `NPI_NUMBER`
- `PERSON_NAME`
- `AADHAAR`
- `PAN`
- `CUSTOM`

The built-in patterns cover the types above except `CUSTOM`; custom patterns are added by label at
scan time and receive the `CUSTOM` type.

After regex matching, `RegexPiiDetector` keeps a match only when its validation succeeds for:

| Entity type | Validation |
| --- | --- |
| `CREDIT_CARD` | Luhn validation |
| `DEA_NUMBER` | DEA checksum |
| `NPI_NUMBER` | Luhn validation |
| `AADHAAR` | Verhoeff validation |
| `PAN` | PAN fixed-format validation |

## Settings

| Property | Default | Meaning |
| --- | --- | --- |
| `dvara.llm-gateway.pii.enabled` | `true` | Enables PII scanning. |
| `dvara.llm-gateway.pii.provider` | `regex` | Uses the built-in regex and checksum detector. |
| `dvara.llm-gateway.pii.default-action` | `LOG` | Action used when no PII-specific rule overrides the result. |
| `dvara.llm-gateway.pii.scan-responses` | `true` | Enables scanning of responses. |
| `dvara.llm-gateway.pii.scan-streaming-responses` | `true` | Enables PII scanning for streaming responses. |
| `dvara.llm-gateway.pii.streaming-scan-window-size` | `256` | Characters buffered before a streaming PII scan. |
| `dvara.llm-gateway.pii.streaming-overlap-margin` | `64` | Characters retained between streaming scan windows. |
| `dvara.llm-gateway.pii.streaming-max-held-characters` | `1000000` | Maximum characters held before a withheld streaming response is refused. |

Configure these properties with `application.yml`, environment variables, or the usual Spring Boot
configuration sources.

Presidio and embedded detection need an `AdditionalPiiDetector` contribution that provides the
matching `presidio` or `embedded` layer. This build does not ship either detector. These settings
take effect only when a matching detector is registered by another module or application.

## Licence

Apache License 2.0. See [LICENSE](../LICENSE).
