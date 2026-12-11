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
    java -ea -jar target/supplyguard.jar policy validate policies/default.policy
    java -ea -jar target/supplyguard.jar simulate --seed 42 --events 200 --workers 4

`simulate` runs the whole pipeline offline (no network, no keys): seeded events go through
the queue and worker threads, the policy decides, and each action is printed instead of performed.
Repeated deliveries are dropped and repeated actions are audited as duplicates.

### Dashboard

A read-only web view of the queue, the actions, the findings per repository and the audit trail
(policy hash and rule line for every action). It listens on 127.0.0.1 only.

    java -jar target/supplyguard.jar simulate --events 400 --rate 15 --dashboard 8080   # watch a run live
    java -jar target/supplyguard.jar dashboard --db data/simulator.db --port 8080      # view a finished run

Then open http://127.0.0.1:8080/.

![Dashboard during a simulated run](docs/images/dashboard.png)

Copy `config.example.yaml` to `config.yaml`. Set the variables listed in
`.env.example` in your shell; the service does not read `.env` files itself.
