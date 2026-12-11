# Use case diagram

UC-1 to UC-5 are from SRS section 4.2.

```mermaid
flowchart LR
  dev([Developer])
  lead([Security lead])
  admin([Administrator])
  gh([GitHub])
  feeds([NVD and GitHub advisories])
  clock([Scheduler])

  subgraph SupplyGuard
    uc1((UC-1 Handle vulnerable dependency on push))
    uc2((UC-2 Handle new advisory))
    uc3((UC-3 Retry failed fix))
    uc4((UC-4 Daily report))
    uc5((UC-5 Update policy))
    audit((View audit log))
    setup((Configure service))
  end

  gh --> uc1
  feeds --> uc2
  clock --> uc2
  clock --> uc4
  uc1 -. extended by .-> uc3
  uc2 -. extended by .-> uc3
  lead --> uc5
  lead --> audit
  admin --> setup
  uc1 --> dev
  uc3 --> dev
  uc4 --> lead
```
