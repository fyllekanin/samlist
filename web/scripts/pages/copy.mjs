/**
 * Texts that only the pages for search engines and first-time visitors use (build-pages.mjs). The rest of a language's
 * page comes from the app's own translations (landing*, seo*), so the two can't drift apart.
 */
export const LANGS = {
  en: {
    name: 'English', locale: 'en_US', open: 'Start a list', android: 'Get the Android app', more: 'More about Samlist', languages: 'Languages',
    shot: 'A grocery list in Samlist, sorted by aisle, on a phone',
  },
  sv: {
    name: 'Svenska', locale: 'sv_SE', open: 'Skapa en lista', android: 'Hämta Android-appen', more: 'Mer om Samlist', languages: 'Språk',
    shot: 'En inköpslista i Samlist, sorterad efter avdelning, i en mobil',
  },
  nb: {
    name: 'Norsk', locale: 'nb_NO', open: 'Lag en liste', android: 'Hent Android-appen', more: 'Mer om Samlist', languages: 'Språk',
    shot: 'En handleliste i Samlist, sortert etter avdeling, på en mobil',
  },
  da: {
    name: 'Dansk', locale: 'da_DK', open: 'Lav en liste', android: 'Hent Android-appen', more: 'Mere om Samlist', languages: 'Sprog',
    shot: 'En indkøbsliste i Samlist, sorteret efter afdeling, på en telefon',
  },
  fi: {
    name: 'Suomi', locale: 'fi_FI', open: 'Tee lista', android: 'Hanki Android-sovellus', more: 'Lisää Samlistista', languages: 'Kielet',
    shot: 'Ostoslista Samlistissa osastoittain järjestettynä puhelimessa',
  },
  de: {
    name: 'Deutsch', locale: 'de_DE', open: 'Liste anlegen', android: 'Android-App holen', more: 'Mehr über Samlist', languages: 'Sprachen',
    shot: 'Eine Einkaufsliste in Samlist, nach Abteilungen sortiert, auf einem Handy',
  },
  es: {
    name: 'Español', locale: 'es_ES', open: 'Crear una lista', android: 'Descargar la app para Android', more: 'Más sobre Samlist', languages: 'Idiomas',
    shot: 'Una lista de la compra en Samlist, ordenada por secciones, en un móvil',
  },
  fr: {
    name: 'Français', locale: 'fr_FR', open: 'Créer une liste', android: 'Obtenir l’appli Android', more: 'En savoir plus sur Samlist', languages: 'Langues',
    shot: 'Une liste de courses dans Samlist, triée par rayon, sur un téléphone',
  },
  nl: {
    name: 'Nederlands', locale: 'nl_NL', open: 'Maak een lijst', android: 'Download de Android-app', more: 'Meer over Samlist', languages: 'Talen',
    shot: 'Een boodschappenlijst in Samlist, gesorteerd per afdeling, op een telefoon',
  },
  it: {
    name: 'Italiano', locale: 'it_IT', open: 'Crea una lista', android: 'Scarica l’app per Android', more: 'Altro su Samlist', languages: 'Lingue',
    shot: 'Una lista della spesa in Samlist, ordinata per reparto, su un telefono',
  },
};

/** Pages about one use, by what people search for. Every topic lists the same page in each language it exists in. */
export const TOPICS = [
  {
    en: {
      path: 'shared-grocery-list',
      title: 'Shared grocery list, sorted by aisle | Samlist',
      description: 'A free grocery list you share with a link. Everyone adds what is missing, Samlist sorts it by aisle, and you see what has already been picked up.',
      h1: 'A grocery list the whole household can use',
      lead: 'Everyone adds what is running out. Whoever is in the store sees the same list, sorted by aisle, and ticks things off as they go.',
      sections: [
        { h: 'Sorted the way the store is', p: ['Write things in any order. Samlist puts fruit with fruit, milk with butter and coffee in the pantry aisle, so you don’t walk back and forth. If your store keeps something elsewhere, move it once and it stays there.'] },
        { h: 'Amounts are understood', p: ['Write “2 liter milk”, “6 eggs” or “chicken 800g”. The amount is shown beside the name, so the list stays easy to read.'] },
        { h: 'Two in the store at once', p: ['When you split up in the store you both see what the other has picked up, right away. Without reception you can still tick things off, and the list catches up afterwards.'] },
        { h: 'A whole recipe in one go', p: ['Paste the ingredients from a recipe and choose what you need to buy. In the Android app you can also take a photo of the recipe.'] },
      ],
      faq: [
        ['How do I share the list?', 'Open the list, press Share and send the link, for example in the family chat. Anyone with the link can add and tick off, without an account.'],
        ['Can I stop sharing?', 'Yes, at any time. The link stops working, and you keep the list.'],
        ['Can I reuse the list next week?', 'Yes. Untick everything, or add an item again and it comes back from the done ones.'],
      ],
    },
    sv: {
      path: 'delad-inkopslista',
      title: 'Delad inköpslista, sorterad efter avdelning | Samlist',
      description: 'Gratis inköpslista som du delar med en länk. Alla fyller på det som saknas, Samlist sorterar efter butikens avdelningar, och du ser vad som redan är plockat.',
      h1: 'En inköpslista för hela hushållet',
      lead: 'Alla skriver upp det som är på väg att ta slut. Den som är i butiken ser samma lista, sorterad efter avdelning, och bockar av på vägen.',
      sections: [
        { h: 'Sorterad som butiken', p: ['Skriv i vilken ordning du vill. Samlist lägger frukt för sig, mjölk med smöret och kaffe i skafferiet, så du slipper gå fram och tillbaka. Har din butik något på ett annat ställe flyttar du det en gång, så stannar det där.'] },
        { h: 'Förstår mängder', p: ['Skriv ”2 liter mjölk”, ”6 ägg” eller ”kyckling 800g”. Mängden visas bredvid namnet, så listan är lätt att läsa.'] },
        { h: 'Två i butiken samtidigt', p: ['Delar ni upp er ser båda direkt vad den andra har plockat. Utan täckning går det ändå att bocka av, och listan hinner ikapp efteråt.'] },
        { h: 'Ett helt recept på en gång', p: ['Klistra in ingredienserna från ett recept och välj vad du behöver köpa. I Android-appen kan du också fota receptet.'] },
      ],
      faq: [
        ['Hur delar jag listan?', 'Öppna listan, tryck på Dela och skicka länken, till exempel i familjechatten. Alla med länken kan lägga till och bocka av, utan konto.'],
        ['Kan jag sluta dela?', 'Ja, när som helst. Länken slutar fungera och du har kvar listan.'],
        ['Kan jag använda listan igen nästa vecka?', 'Ja. Ta bort alla bockar, eller skriv en vara igen så kommer den tillbaka från de avbockade.'],
      ],
    },
  },
  {
    en: {
      path: 'packing-list',
      title: 'Packing list to share and tick off together | Samlist',
      description: 'A ready packing list for a week away: clothes, toiletries, papers and chargers. Copy it, change what you like, and share it with everyone who is going.',
      h1: 'A packing list you can share with everyone going',
      lead: 'Copy the list below, paste it into Samlist and remove what you don’t need. Send the link, and everyone sees what is packed and what is missing.',
      list: {
        h: 'Packing list for a week',
        copy: 'Copy the list',
        copied: 'Copied. Now paste it in Samlist',
        groups: [
          ['Papers and money', ['Passport or ID card', 'Tickets and bookings', 'Bank cards', 'Insurance card', 'Driving licence']],
          ['Clothes', ['Underwear and socks', 'T-shirts', 'Trousers or shorts', 'Warm sweater', 'Rain jacket', 'Comfortable shoes', 'Sleepwear', 'Swimwear']],
          ['Toiletries', ['Toothbrush and toothpaste', 'Shampoo and soap', 'Deodorant', 'Medicines', 'Sunscreen', 'Plasters']],
          ['Electronics', ['Phone charger', 'Power bank', 'Plug adapter', 'Headphones']],
          ['For the journey', ['Water bottle', 'Snacks', 'Something to read', 'Sunglasses']],
        ],
      },
      sections: [
        { h: 'How to use it', p: ['Press “Copy the list”. In Samlist, make a checklist, press “Add many” and paste. You choose which lines to keep before they are added.'] },
        { h: 'One place for the whole trip', p: ['Make a collection for the trip and put the packing list next to the food list and the things you want to do. Share the collection, and everyone gets all of it, also lists you add later.'] },
        { h: 'Next time is quicker', p: ['Keep the list after the trip. Untick everything, and it is ready again.'] },
      ],
      faq: [
        ['Can each person have a list of their own?', 'Yes. Make one list per person and put them in the same collection, so nobody packs the same thing twice.'],
        ['Does the list work on the plane?', 'Yes. Lists you have opened are also there without internet.'],
      ],
    },
    sv: {
      path: 'packlista',
      title: 'Packlista att dela och bocka av tillsammans | Samlist',
      description: 'En färdig packlista för en vecka: kläder, hygien, papper och laddare. Kopiera den, ändra det du vill och dela den med alla som ska med på resan.',
      h1: 'En packlista att dela med alla som ska med',
      lead: 'Kopiera listan här nedanför, klistra in den i Samlist och ta bort det du inte behöver. Skicka länken, så ser alla vad som är packat och vad som saknas.',
      list: {
        h: 'Packlista för en vecka',
        copy: 'Kopiera listan',
        copied: 'Kopierad. Klistra in den i Samlist',
        groups: [
          ['Papper och pengar', ['Pass eller ID-kort', 'Biljetter och bokningar', 'Bankkort', 'Försäkringskort', 'Körkort']],
          ['Kläder', ['Underkläder och strumpor', 'T-shirtar', 'Byxor eller shorts', 'Varm tröja', 'Regnjacka', 'Sköna skor', 'Sovkläder', 'Badkläder']],
          ['Hygien', ['Tandborste och tandkräm', 'Schampo och tvål', 'Deodorant', 'Mediciner', 'Solkräm', 'Plåster']],
          ['Elektronik', ['Mobilladdare', 'Powerbank', 'Reseadapter', 'Hörlurar']],
          ['Till resan', ['Vattenflaska', 'Något att äta', 'Något att läsa', 'Solglasögon']],
        ],
      },
      sections: [
        { h: 'Så använder du den', p: ['Tryck på ”Kopiera listan”. Skapa en checklista i Samlist, tryck på ”Lägg till flera” och klistra in. Du väljer vilka rader du vill ha innan de läggs till.'] },
        { h: 'Allt för resan på ett ställe', p: ['Gör en samling för resan och lägg packlistan bredvid matlistan och det ni vill göra. Dela samlingen, så får alla allt, även listor du lägger till senare.'] },
        { h: 'Snabbare nästa gång', p: ['Spara listan efter resan. Ta bort alla bockar, så är den redo igen.'] },
      ],
      faq: [
        ['Kan var och en ha sin egen lista?', 'Ja. Gör en lista per person och lägg dem i samma samling, så packar ingen samma sak två gånger.'],
        ['Fungerar listan på flyget?', 'Ja. Listor du har öppnat finns där även utan internet.'],
      ],
    },
  },
];
