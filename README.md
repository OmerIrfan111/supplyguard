# SupplyGuard

Agentic supply-chain security system (Software Construction, NUST SEECS).

Team: Omer Irfan (@OmerIrfan111), Musa Nadeem (@MusaNadeem), Ali Abdullah (@nowayitsme-eng).

## Build

Needs JDK 21 and Git. Docker and Node.js 22 are needed for later features.

    ./mvnw verify          # Linux
    .\mvnw.cmd verify      # Windows

## Run

    java -ea -jar target/supplyguard.jar doctor
    java -ea -jar target/supplyguard.jar run --config config.yaml

Copy `config.example.yaml` to `config.yaml`. Set the variables listed in
`.env.example` in your shell; the service does not read `.env` files itself.
