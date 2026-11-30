package com.example.demo;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// Unit-Tests für die Geschäftslogik, ohne Spring-Kontext und ohne Datenbank (Repositories sind gemockt)
class ShoppinglistServiceTests {

	private ShoppinglistRepository repository;
	private ShoppinglistEntryRepository entryRepository;
	private ShoppinglistService service;

	@BeforeEach
	void setUp() {
		repository = mock(ShoppinglistRepository.class);
		entryRepository = mock(ShoppinglistEntryRepository.class);
		service = new ShoppinglistService(repository, entryRepository);
		when(repository.save(any())).thenAnswer(aufruf -> aufruf.getArgument(0));
	}

	@Test
	void neueListeBekommtGetrimmtenNamenUndBesitzer() {
		Shoppinglist liste = service.create("  Wocheneinkauf  ", "timo@example.com");

		assertThat(liste.getName()).isEqualTo("Wocheneinkauf");
		assertThat(liste.getOwner()).isEqualTo("timo@example.com");
		verify(repository).save(liste);
	}

	@Test
	void produktWirdMitLeerenStattNullFeldernAngelegt() {
		Shoppinglist liste = new Shoppinglist("Party", "max@example.com");
		when(repository.findById(1L)).thenReturn(Optional.of(liste));

		ShoppinglistEntry produkt = service.addProdukt(1L, "max@example.com", new NeuesProdukt(" Chips ", 3, null, null));

		assertThat(produkt.getName()).isEqualTo("Chips");
		assertThat(produkt.getMenge()).isEqualTo(3);
		assertThat(produkt.getMarkt()).isEmpty();
		assertThat(produkt.getNotiz()).isEmpty();
		assertThat(produkt.isErledigt()).isFalse();
		assertThat(liste.getProdukte()).containsExactly(produkt);
	}

	@Test
	void fremdeListeWirdWieNichtVorhandenBehandelt() {
		when(repository.findById(1L)).thenReturn(Optional.of(new Shoppinglist("Privat", "tom@example.com")));

		assertThatThrownBy(() -> service.addProdukt(1L, "anna@example.com", new NeuesProdukt("Milch", 1, "", "")))
				.isInstanceOfSatisfying(ResponseStatusException.class,
						fehler -> assertThat(fehler.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
		verify(entryRepository, never()).save(any());
	}

	@Test
	void mitgliedDarfListeNichtLoeschen() {
		Shoppinglist liste = new Shoppinglist("WG", "tom@example.com");
		liste.getMitglieder().add("pia@example.com");
		when(repository.findById(1L)).thenReturn(Optional.of(liste));

		assertThatThrownBy(() -> service.delete(1L, "pia@example.com"))
				.isInstanceOfSatisfying(ResponseStatusException.class,
						fehler -> assertThat(fehler.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
		verify(repository, never()).delete(any());
	}

	@Test
	void einladungAnnehmenMachtPersonZumMitglied() {
		Shoppinglist liste = new Shoppinglist("WG", "tom@example.com");
		liste.setEinladung("abc", Instant.now().plusSeconds(3600));
		when(repository.findByEinladungToken("abc")).thenReturn(Optional.of(liste));

		service.einladungAnnehmen("abc", "pia@example.com");
		service.einladungAnnehmen("abc", "tom@example.com"); // Besitzer wird nicht zum Mitglied

		assertThat(liste.getMitglieder()).containsExactly("pia@example.com");
	}

	@Test
	void abgelaufeneEinladungWirdAbgelehnt() {
		Shoppinglist liste = new Shoppinglist("WG", "tom@example.com");
		liste.setEinladung("alt", Instant.now().minusSeconds(60));
		when(repository.findByEinladungToken("alt")).thenReturn(Optional.of(liste));

		assertThatThrownBy(() -> service.einladungAnnehmen("alt", "pia@example.com"))
				.isInstanceOfSatisfying(ResponseStatusException.class,
						fehler -> assertThat(fehler.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
		assertThat(liste.getMitglieder()).isEmpty();
	}

	@Test
	void mitgliedKannNurSichSelbstEntfernen() {
		Shoppinglist liste = new Shoppinglist("WG", "tom@example.com");
		liste.getMitglieder().add("pia@example.com");
		liste.getMitglieder().add("ben@example.com");
		when(repository.findById(1L)).thenReturn(Optional.of(liste));

		assertThatThrownBy(() -> service.mitgliedEntfernen(1L, "ben@example.com", "pia@example.com"))
				.isInstanceOfSatisfying(ResponseStatusException.class,
						fehler -> assertThat(fehler.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));

		service.mitgliedEntfernen(1L, "pia@example.com", "pia@example.com");
		assertThat(liste.getMitglieder()).containsExactly("ben@example.com");
	}

}
