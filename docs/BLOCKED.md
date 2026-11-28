# What still needs a person

Everything below is blocked on something only you can provide (a login, an account, a click). Each item says exactly
what to do. Nothing here is half-done or left running in AWS.

## 1. AWS demonstration (Plan 3, Task 9): sign in to AWS, then run it

**Why blocked:** your AWS SSO session had expired (`Your session has expired. Please reauthenticate using 'aws login'`)
and signing in needs a browser. No AWS resources were created in this run.

**What to do:**
1. `aws login` (use the same AWS account as before; region `us-east-2` is already set in `infra/config.env`).
2. Ask Claude to "run Task 9 of Plan 3 only" (`docs/superpowers/plans/2026-11-27-plan-3-finish-and-ship.md`). It creates the
   stack, checks the security properties, captures screenshots and a recording of the live site, proves the rollback and
   the CD pipeline once, tears everything down and proves it with `infra/inventory.sh`. About 1.5 hours, about $1 while up.

**Everything it needs is ready:** the scripts (`infra/`), the complete teardown and leftover check, the deploy script, the
deploy workflow (it skips itself until AWS variables exist) and the capture tool (`e2e/`).

If you would rather do it by hand: follow `infra/README.md` (run `03` to `07` in order, each with `DRY_RUN=1` first,
then `infra/99-teardown.sh` and `infra/inventory.sh`).

## 2. Free always-on hosting (Plan 3, Task 10, step 5): create the free VM

**Why blocked:** it needs a Google Cloud (or Oracle) account with a card. Everything else is built and tested locally.

**What to do:** follow `docs/DEPLOY-FREE.md` (about 30 minutes): create the `e2-micro` VM, run `deploy/free-vm/setup-vm.sh`,
create `/opt/certwatcher/.env`, add four GitHub settings, run the `Deploy to free VM` workflow. Check the VM's monthly
cost estimate first (the public IPv4 charge is unverified).

## 3. Your Mac is almost out of disk space

During this run the data volume reached 100% full (953 MiB free of 228 GB), which stopped Docker Desktop from starting.
I did **not** delete any of your files. I restarted Docker Desktop and pruned only Docker's build cache (5.7 GB inside
Docker's disk image). About 2.9 GiB is free on the host now, which is still tight.

Biggest consumers I measured (read-only): Docker Desktop 30 GB, Application Support 22 GB, Downloads 12 GB,
Library/Caches 9.8 GB, Desktop 4.8 GB. Docker also holds about 12 GB of reclaimable images (old projects).
Freeing space is your call; if Docker misbehaves again, free a few GB first.
