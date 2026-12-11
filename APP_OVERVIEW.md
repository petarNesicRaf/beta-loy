# Loyalty aplikacija – opis iz ugla korisnika

Ovo je loyalty platforma za ugostiteljske objekte (kafiće, restorane, barove, pekare, brzu hranu i slično). Mušterije skupljaju poene tako što skeniraju fiskalne račune i te poene troše na nagrade. Svaki biznis (firma) može imati više objekata. Poeni se vode **posebno za svaki objekat**, pa poeni iz jednog kafića ne važe u drugom.

U sistemu postoje tri tipa korisnika: **mušterija**, **staff** (konobar ili kasir) i **owner** (vlasnik biznisa). Postoji i **platform admin**, koji nove biznise uvodi u sistem.

## Kako biznis ulazi u sistem
Platform admin registruje novi biznis: naziv, PIB, email i lozinku vlasnika i prvi objekat. Time se automatski pravi owner nalog. Vlasnik se zatim prijavljuje i sam podešava sve ostalo.

---

## Mušterija (mobilna aplikacija)

**Nalog**
- Registracija emailom i lozinkom ili prijava preko Google naloga.
- Profil sa korisničkim imenom, imenom za prikaz i telefonom. Može da promeni lozinku ili obriše nalog.

**Pronalaženje objekata**
- Pregled svih aktivnih objekata i pretraga po nazivu i tipu (tipovi u sistemu: COFFEE, DRINKS, FAST_FOOD, DEFAULT).
- Stranica objekta prikazuje adresu, sliku, trenutno stanje poena mušterije u tom objektu i aktuelne nagrade.
- Objekte može da sačuva u **omiljene**.
- Ima listu „mojih objekata“, odnosno mesta gde već ima poene, kao i pregled svih nagrada koje može da uzme.

**Skupljanje poena: skeniranje računa**
- Posle kupovine skenira QR kod sa fiskalnog računa. Aplikacija šalje iznos, vreme izdavanja, PIB i sirovi sadržaj QR koda.
- Sistem proverava da PIB sa računa odgovara PIB-u objekta. Ako ne odgovara, račun se odbija.
- Isti račun ne može da se iskoristi dva puta.
- Broj poena zavisi od pravila koje je vlasnik postavio za taj objekat (iznos × faktor, uz izabrano zaokruživanje). Ako pravila nema, važi podrazumevano: 1 poen na svakih 100 dinara.
- Poeni se dodaju odmah.

**Deljenje računa sa prijateljima (split)**
- Kada je društvo zajedno platilo, onaj ko skenira račun može poene da podeli sa prijateljima: **jednako** ili u **prilagođenim procentima**.
- Svaki prijatelj dobija zahtev koji može da prihvati (tada dobija poene) ili odbije. Odbijeni deo propada i ne prebacuje se nikome.
- Onaj ko je skenirao račun svoj deo dobija odmah.

**Prijatelji**
- Pretraga drugih mušterija po korisničkom imenu i slanje zahteva za prijateljstvo.
- Dolazne zahteve može da prihvati ili odbije, a poslate može da otkaže.
- Račun može da se podeli samo sa prihvaćenim prijateljima.

**Trošenje poena: nagrade**
- U objektu izabere nagradu, na primer besplatnu kafu za 100 poena, i potvrdi da želi da je iskoristi.
- Aplikacija prikaže **QR kod i ispod njega kod od 6 cifara**, uz tekst „Pokaži konobaru“, naziv nagrade, cenu u poenima i odbrojavanje. Kod važi **5 minuta** i samo u tom objektu.
- Poeni se **ne skidaju** dok konobar ne potvrdi. Ako mušterija otkaže ili kod istekne, ništa se nije desilo.
- Na ekranu se odmah vidi stanje: čeka se konobar → potvrđeno, odbijeno ili isteklo. Istekao kod se jednim dugmetom zamenjuje novim. Ako izađe iz aplikacije i vrati se, kod je i dalje tu.
- U jednom objektu mušterija može da ima samo jedan aktivan kod.

**Istorija**
- Lista svih skeniranih računa i koliko poena je svaki doneo.
- Kompletna istorija poena (zarađeno i potrošeno), ukupno ili po objektu.
- Istorija preuzetih nagrada i opšta statistika mušterije.

---

## Staff (konobar ili kasir)

Konobar koristi svoj telefon i prijavljuje se Google-om ili Apple-om, kao i mušterija. U aplikaciji izabere **„Radim u lokalu“** i unese **kod lokala** koji mu je dao vlasnik. Vlasnik u svom delu vidi zahtev (ime i email) i **odobrava** ga ili odbija; vlasnik ne pravi naloge ni lozinke. Posle odobrenja konobar bira „Uđi kao konobar“ ili „Uđi kao gost“, jer isti nalog može i da skuplja poene. Jedna osoba radi u jednom lokalu iste firme. Konobar ne može sam sebi da potvrdi nagradu. Kad vlasnik deaktivira konobara, konobar ne može da obnovi sesiju, a pristup mu prestaje najkasnije za sat vremena, kad istekne token koji već ima. Kad osoba obriše svoj nalog, gase se i svi njeni staff profili. Staff vidi i radi samo u objektu kome je dodeljen.

- **Skener nagrada** (glavni ekran): konobar skenira QR sa telefona mušterije ili ukuca kod od 6 cifara. Odmah vidi ime i korisničko ime mušterije, nagradu, cenu i koliko će joj poena ostati, i bira **„Potvrdi“** ili **„Odbij“**. Posle potvrde se vraća na skener.
- Kod važi samo jednom i samo u svom objektu; ako dva konobara skeniraju isti kod, samo jedan može da ga potvrdi. Ako mušterija nema dovoljno poena, konobar to vidi i ne može da potvrdi. Pamti se koji konobar je potvrdio koju nagradu.
- Posle više pogrešnih kodova skener se privremeno blokira, da kod ne bi mogao da se pogodi nasumično.
- **Red nagrada na čekanju** (sporedni ekran): stari način, zahtevi koje staff **odobrava ili odbija** (uz razlog).
- Pri potvrdi/odobravanju sistem sam proverava da li mušterija ima dovoljno poena, da li ima nagrade na stanju i da li je prešla dnevni limit. Ako nema nagrade ili je limit pređen, zahtev se automatski odbija.
- Kada fizički preda nagradu, staff je označava kao **preuzetu**.
- **Pretraga mušterija** po emailu ili korisničkom imenu, pregled njihovog stanja poena i istorije nagrada u tom objektu.
- Pregled računa skeniranih u objektu.
- Svoj profil i promena lozinke.

---

## Owner (vlasnik biznisa)

Vlasnik ima sve što ima staff, plus upravljanje biznisom.

**Objekti**
- Otvaranje novih objekata: naziv, adresa, grad, vremenska zona, tip i PIB.
- Izmena podataka, aktiviranje i deaktiviranje, postavljanje slike i lokacije na mapi.

**Zaposleni**
- Pravljenje staff naloga, dodela uloga (STAFF ili OWNER), aktiviranje i deaktiviranje, brisanje.
- Dodela zaposlenih objektima i njihovo uklanjanje.

**Nagrade**
- Pravljenje nagrada po objektu: naziv, opis, cena u poenima, slika i nivo (BRONZE/SILVER/GOLD).
- Opciona ograničenja: količina na stanju, limit po mušteriji dnevno, period važenja (od–do).
- Aktiviranje, deaktiviranje i brisanje nagrada.

**Pravila poena**
- Za svaki objekat vlasnik određuje koliko poena donosi potrošnja (faktor i način zaokruživanja).

**Kontrola računa**
- Može da poništi sumnjiv ili pogrešan račun.
- Ima pregled istorije svih zahteva za nagrade po objektu.

---

## Owner dashboard (analitika)

Dashboard je dostupan samo vlasniku i prikazuje se po objektu, za izabrani period:

- **Rezime (KPI)**: prihod, broj poseta, broj jedinstvenih mušterija, prosečan račun, izdati i potrošeni poeni. Za svaki pokazatelj prikazuje se **promena u %** u odnosu na prethodni period iste dužine.
- **Prihod kroz vreme**: grafikon prihoda i broja poseta po danu, nedelji ili mesecu.
- **Toplotna mapa poseta**: posete po danu u nedelji i satu, pa se vidi kada je najveća gužva.
- **Mušterije**: nove naspram povratnih i raspodela po učestalosti dolazaka.
- **Zadržavanje (retention)**: kohortna tabela koja za mušterije koje su prvi put došle u određenom mesecu pokazuje koliko ih se vratilo narednih meseci (podrazumevano 6 meseci).
- **Izgubljene mušterije**: lista mušterija koje nisu dolazile poslednjih N dana (podrazumevano 30), sa datumom poslednje posete, za ciljane akcije vraćanja.
- **Nagrade**: najpopularnije nagrade (broj preuzimanja i potrošeni poeni), procenat odobrenih i odbijenih zahteva i prosečno vreme dok staff ne odluči o zahtevu.

---

## Bitna pravila ukratko
- Poeni su vezani za konkretan objekat.
- Jedan račun može da se iskoristi samo jednom, a PIB mora da odgovara objektu.
- Poeni za nagradu se skidaju tek kad konobar potvrdi kod, a kod ističe posle 5 minuta.
- Staff vidi samo objekte kojima je dodeljen, a nijedan biznis ne vidi podatke drugog.
- Previše neuspešnih prijava privremeno zaključava nalog na 15 minuta.
- Push obaveštenja stižu kad konobar potvrdi ili odbije nagradu, kad prijatelj podeli račun ili pošalje/prihvati zahtev za prijateljstvo, kad vlasnik odobri ili odbije zahtev konobara, i vlasniku kad novi konobar traži pristup. Dok je ekran sa QR kodom otvoren, aplikacija i dalje sama proverava status, jer je to brže.
