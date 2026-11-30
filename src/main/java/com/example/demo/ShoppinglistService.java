package com.example.demo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class ShoppinglistService {

	// INFO für normale Aktionen, WARN für verweigerte Zugriffe. Personen werden nur maskiert geloggt, Tokens nie.
	private static final Logger log = LoggerFactory.getLogger(ShoppinglistService.class);

	private final ShoppinglistRepository repository;
	private final ShoppinglistEntryRepository entryRepository;

	public ShoppinglistService(ShoppinglistRepository repository, ShoppinglistEntryRepository entryRepository) {
		this.repository = repository;
		this.entryRepository = entryRepository;
	}

	// Wie lange ein Einladungslink gilt
	private static final Duration EINLADUNG_GUELTIG = Duration.ofDays(7);

	// Eigene und mit der Person geteilte Listen
	public List<Shoppinglist> getAllFor(String person) {
		return repository.findSichtbareListen(person);
	}

	public Shoppinglist create(String name, String owner) {
		Shoppinglist liste = repository.save(new Shoppinglist(name.trim(), owner));
		log.info("Liste {} angelegt von {}", liste.getId(), maskiert(owner));
		return liste;
	}

	@Transactional
	public Shoppinglist rename(Long listeId, String person, String name) {
		Shoppinglist liste = findeListeMitZugriff(listeId, person);
		liste.setName(name.trim()); // wird am Ende der Transaktion automatisch gespeichert
		return liste;
	}

	@Transactional
	public void delete(Long listeId, String owner) {
		repository.delete(findeEigeneListe(listeId, owner)); // löscht die Produkte mit (cascade)
		log.info("Liste {} gelöscht von {}", listeId, maskiert(owner));
	}

	@Transactional
	public ShoppinglistEntry addProdukt(Long listeId, String person, NeuesProdukt neu) {
		Shoppinglist liste = findeListeMitZugriff(listeId, person);
		ShoppinglistEntry produkt = new ShoppinglistEntry(neu.name().trim(), neu.menge(), ohneNull(neu.markt()),
				ohneNull(neu.notiz()), false);
		entryRepository.save(produkt); // vergibt die id
		liste.getProdukte().add(produkt); // verknüpft das Produkt beim Speichern mit der Liste
		log.info("Produkt {} zu Liste {} hinzugefügt von {}", produkt.getId(), listeId, maskiert(person));
		return produkt;
	}

	@Transactional
	public ShoppinglistEntry setErledigt(Long listeId, Long produktId, String person, boolean erledigt) {
		ShoppinglistEntry produkt = findeProdukt(findeListeMitZugriff(listeId, person), produktId);
		produkt.setErledigt(erledigt); // wird am Ende der Transaktion automatisch gespeichert
		return produkt;
	}

	// Besitzer und Mitglieder dürfen Name, Menge, Markt und Notiz ändern; "erledigt" bleibt wie es ist
	@Transactional
	public ShoppinglistEntry updateProdukt(Long listeId, Long produktId, String person, NeuesProdukt geaendert) {
		ShoppinglistEntry produkt = findeProdukt(findeListeMitZugriff(listeId, person), produktId);
		produkt.bearbeiten(geaendert.name().trim(), geaendert.menge(), ohneNull(geaendert.markt()),
				ohneNull(geaendert.notiz())); // wird am Ende der Transaktion automatisch gespeichert
		return produkt;
	}

	@Transactional
	public void deleteProdukt(Long listeId, Long produktId, String person) {
		Shoppinglist liste = findeListeMitZugriff(listeId, person);
		liste.getProdukte().remove(findeProdukt(liste, produktId)); // orphanRemoval löscht die Zeile
		log.info("Produkt {} aus Liste {} gelöscht von {}", produktId, listeId, maskiert(person));
	}

	// Nur der Besitzer darf einen neuen Link erzeugen; ein alter Link wird dadurch ungültig
	@Transactional
	public EinladungsLink einladungErstellen(Long listeId, String person) {
		Shoppinglist liste = findeEigeneListe(listeId, person);
		liste.setEinladung(UUID.randomUUID().toString(), Instant.now().plus(EINLADUNG_GUELTIG));
		log.info("Einladungslink für Liste {} erstellt von {}", listeId, maskiert(person)); // Token selbst nicht loggen
		return new EinladungsLink(liste.getEinladungToken(), liste.getEinladungGueltigBis());
	}

	// Liefert den aktuellen Link, falls es einen gültigen gibt
	@Transactional(readOnly = true)
	public EinladungsLink einladungLesen(Long listeId, String person) {
		Shoppinglist liste = findeEigeneListe(listeId, person);
		if (liste.getEinladungToken() == null || liste.getEinladungGueltigBis().isBefore(Instant.now())) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Kein gültiger Einladungslink");
		}
		return new EinladungsLink(liste.getEinladungToken(), liste.getEinladungGueltigBis());
	}

	@Transactional
	public void einladungWiderrufen(Long listeId, String person) {
		findeEigeneListe(listeId, person).setEinladung(null, null);
		log.info("Einladungslink für Liste {} widerrufen von {}", listeId, maskiert(person));
	}

	@Transactional(readOnly = true)
	public EinladungsInfo einladungAnsehen(String token, String person) {
		Shoppinglist liste = findeEinladung(token);
		return new EinladungsInfo(liste.getId(), liste.getName(), liste.getOwner(), liste.hatZugriff(person));
	}

	@Transactional
	public Shoppinglist einladungAnnehmen(String token, String person) {
		Shoppinglist liste = findeEinladung(token);
		if (!liste.istBesitzer(person) && liste.getMitglieder().add(person)) {
			log.info("Einladung zu Liste {} angenommen von {}", liste.getId(), maskiert(person));
		}
		return liste;
	}

	// Der Besitzer kann Mitglieder entfernen, ein Mitglied kann sich selbst entfernen (Liste verlassen)
	@Transactional
	public void mitgliedEntfernen(Long listeId, String mitglied, String person) {
		Shoppinglist liste = findeListeMitZugriff(listeId, person);
		if (!liste.istBesitzer(person) && !mitglied.equals(person)) {
			log.warn("Zugriff verweigert: {} wollte {} aus Liste {} entfernen", maskiert(person), maskiert(mitglied), listeId);
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Nur der Besitzer kann andere entfernen");
		}
		if (!liste.getMitglieder().remove(mitglied)) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Kein Mitglied dieser Liste");
		}
		if (mitglied.equals(person)) {
			log.info("Liste {} verlassen von {}", listeId, maskiert(person));
		} else {
			log.info("Mitglied {} aus Liste {} entfernt von {}", maskiert(mitglied), listeId, maskiert(person));
		}
	}

	private Shoppinglist findeEinladung(String token) {
		return repository.findByEinladungToken(token)
				.filter(liste -> liste.getEinladungGueltigBis().isAfter(Instant.now()))
				.orElseThrow(() -> {
					log.warn("Ungültige oder abgelaufene Einladung aufgerufen");
					return new ResponseStatusException(HttpStatus.NOT_FOUND, "Einladung ungültig oder abgelaufen");
				});
	}

	// Besitzer und Mitglieder dürfen die Liste sehen und bearbeiten.
	// Fremde Listen behandeln wir wie nicht vorhandene (404), damit niemand fremde ids ausprobieren kann.
	private Shoppinglist findeListeMitZugriff(Long listeId, String person) {
		return repository.findById(listeId)
				.filter(liste -> liste.hatZugriff(person))
				.orElseThrow(() -> {
					log.warn("Zugriff verweigert: Liste {} gibt es nicht oder sie gehört nicht {}", listeId, maskiert(person));
					return new ResponseStatusException(HttpStatus.NOT_FOUND, "Liste nicht gefunden");
				});
	}

	// Löschen und Teilen darf nur der Besitzer
	private Shoppinglist findeEigeneListe(Long listeId, String person) {
		Shoppinglist liste = findeListeMitZugriff(listeId, person);
		if (!liste.istBesitzer(person)) {
			log.warn("Zugriff verweigert: {} ist nicht Besitzer von Liste {}", maskiert(person), listeId);
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Nur der Besitzer darf das");
		}
		return liste;
	}

	// "timo@example.com" -> "ti***@example.com", andere Kennungen -> "ab***"
	static String maskiert(String person) {
		if (person == null || person.isBlank()) return "unbekannt";
		int at = person.indexOf('@');
		String name = at >= 0 ? person.substring(0, at) : person;
		String sichtbar = name.substring(0, Math.min(2, name.length()));
		return sichtbar + "***" + (at >= 0 ? person.substring(at) : "");
	}

	private static String ohneNull(String text) {
		return text == null ? "" : text.trim();
	}

	private ShoppinglistEntry findeProdukt(Shoppinglist liste, Long produktId) {
		return liste.getProdukte().stream()
				.filter(produkt -> produkt.getId().equals(produktId))
				.findFirst()
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Produkt nicht gefunden"));
	}

}
