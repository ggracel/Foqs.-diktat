# foqs. diktat

Android aplikacija za diktiranje s Soniox API. Dvojni pritisk stranskega gumba zacne snemanje, drugi ga ustavi in tekst se vpise tja, kjer je kurzor.

- Gradnja: vsak push na `main` v GitHub Actions zgradi `foqs-diktat.apk` (zavihek Actions ali Releases).
- Soniox kljuc ni v kodi. Vpise se v nastavitvah aplikacije in ostane na telefonu.
- `app/debug.keystore` je stalen razvojni podpis, da se nova verzija namesti cez staro. Ni skrivnost in ni za Play Store.

Nacrt in status: `foqs-diktat-nacrt.html`.
