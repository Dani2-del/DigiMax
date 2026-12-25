(() => {
  const search = document.querySelector('#catalog-search');
  const category = document.querySelector('#category-filter');
  const platform = document.querySelector('#platform-filter');
  const sort = document.querySelector('#price-sort');
  const count = document.querySelector('#catalog-result-count');
  const cards = [...document.querySelectorAll('.product-card')];
  if (!search || !category || !platform || !sort || cards.length === 0) return;

  const normalize = value => (value || '').normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLocaleLowerCase('es');

  function updateCatalog() {
    const query = normalize(search.value.trim());
    const selectedCategory = category.value;
    const selectedPlatform = platform.value;
    let visible = 0;

    document.querySelectorAll('.product-grid').forEach(grid => {
      const groupCards = [...grid.querySelectorAll('.product-card')];
      if (sort.value !== 'default') {
        const direction = sort.value === 'asc' ? 1 : -1;
        groupCards.sort((left, right) => direction * (Number(left.dataset.price) - Number(right.dataset.price)));
        groupCards.forEach(card => grid.appendChild(card));
      }
      groupCards.forEach(card => {
        const searchable = normalize(`${card.dataset.name} ${card.dataset.description} ${card.dataset.category} ${card.dataset.platforms}`);
        const matches = searchable.includes(query)
          && (!selectedCategory || card.dataset.category === selectedCategory)
          && (!selectedPlatform || card.dataset.platform === selectedPlatform);
        card.hidden = !matches;
        if (matches) visible++;
      });
      const group = grid.closest('.platform-group');
      if (group) group.hidden = group.querySelectorAll('.product-card:not([hidden])').length === 0;
    });
    count.textContent = `${visible} ${visible === 1 ? 'resultado' : 'resultados'}`;
  }

  [search, category, platform, sort].forEach(control => control.addEventListener('input', updateCatalog));
  updateCatalog();
})();
