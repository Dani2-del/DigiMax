(() => {
  const form = document.getElementById("messages-form");
  const picker = document.getElementById("recipient-picker");
  if (!form || !picker) return;

  const modeRadios = document.querySelectorAll("input[name='recipientModeChoice']");
  const modeInput = document.getElementById("recipient-mode-input");
  const recipientIdInput = document.getElementById("recipient-id-input");
  const groupHiddenInputs = document.getElementById("group-hidden-inputs");
  const fields = document.getElementById("message-fields");
  const stepNote = document.getElementById("compose-step-note");

  const searchLabel = document.getElementById("recipient-search-label");
  const searchInput = document.getElementById("recipient-search");
  const resultsBox = document.getElementById("recipient-results");
  const searchStatus = document.getElementById("recipient-search-status");

  const selectedCard = document.getElementById("recipient-selected");
  const selectedName = document.getElementById("recipient-selected-name");
  const selectedEmail = document.getElementById("recipient-selected-email");
  const changeBtn = document.getElementById("recipient-change");

  const groupBox = document.getElementById("group-selected");
  const groupCount = document.getElementById("group-count");
  const groupChips = document.getElementById("group-chips");
  const groupHint = document.getElementById("group-hint");
  const groupClearBtn = document.getElementById("group-clear");

  const allBanner = document.getElementById("all-recipients-banner");
  const imageField = document.getElementById("message-image-field");
  const imageInput = document.getElementById("message-image-input");
  const imageNote = document.getElementById("message-image-note");

  const templatePicker = document.getElementById("template-picker");
  const categorySelect = document.getElementById("message-category");
  const subjectInput = document.getElementById("message-subject");
  const bodyInput = document.getElementById("message-body");
  const charCount = document.getElementById("message-char-count");
  const submitBtn = document.getElementById("message-submit-btn");

  const confirmDialog = document.getElementById("confirm-send-dialog");
  const confirmAudience = document.getElementById("confirm-audience");
  const confirmCategory = document.getElementById("confirm-category");
  const confirmSubject = document.getElementById("confirm-subject");
  const confirmBody = document.getElementById("confirm-body");
  const confirmSubmit = document.getElementById("confirm-submit");
  const confirmEdit = document.getElementById("confirm-edit");
  const confirmCancelTop = document.getElementById("confirm-cancel-top");

  const searchUrl = picker.dataset.searchUrl;
  const systemName = picker.dataset.systemName || "este sistema";
  const activeCount = form.dataset.activeCount;
  const categoryLabels = {
    GENERAL: "General",
    IMPORTANTE: "Importante",
    ACCION_REQUERIDA: "Requiere acción"
  };

  let mode = "INDIVIDUAL";
  let selectedUser = null;
  const groupUsers = new Map();
  let debounceTimer = null;
  let searchSeq = 0;
  let confirmed = false;

  function setStatus(text, isError = false) {
    searchStatus.textContent = text;
    searchStatus.classList.toggle("is-error", isError);
  }

  function updateCharCount() {
    charCount.textContent = `${bodyInput.value.length} / 3000 caracteres`;
  }

  function syncFormState() {
    modeInput.value = mode;
    groupHiddenInputs.replaceChildren();
    recipientIdInput.value = "";

    const isIndividual = mode === "INDIVIDUAL";
    const isGroup = mode === "GROUP";
    const isAll = mode === "ALL";

    picker.hidden = isAll;
    allBanner.hidden = !isAll;
    imageField.hidden = !isIndividual;
    imageInput.disabled = !isIndividual;
    if (!isIndividual) imageInput.value = "";
    imageNote.hidden = isIndividual;

    let readyToCompose = false;

    if (isIndividual) {
      searchLabel.textContent = "Destinatario";
      const hasUser = Boolean(selectedUser);
      selectedCard.hidden = !hasUser;
      searchInput.hidden = hasUser;
      searchStatus.hidden = hasUser;
      if (hasUser) {
        selectedName.textContent = selectedUser.name || selectedUser.email;
        selectedEmail.textContent = selectedUser.roleLabel
          ? `${selectedUser.email} · ${selectedUser.roleLabel}`
          : selectedUser.email || "";
        recipientIdInput.value = selectedUser.id;
        resultsBox.hidden = true;
      } else {
        setStatus(
          searchInput.value.trim().length < 2
            ? `Escribe al menos dos caracteres para buscar cuentas de ${systemName}.`
            : searchStatus.textContent,
          false
        );
      }
      groupBox.hidden = true;
      readyToCompose = hasUser;
      stepNote.textContent = "Selecciona un usuario para habilitar el formulario de mensaje y sus plantillas.";
      submitBtn.textContent = "Revisar y enviar";
    } else if (isGroup) {
      searchLabel.textContent = "Agregar usuarios al grupo";
      selectedCard.hidden = true;
      searchInput.hidden = false;
      searchStatus.hidden = false;
      groupBox.hidden = false;
      renderGroupChips();
      groupUsers.forEach((user) => {
        const input = document.createElement("input");
        input.type = "hidden";
        input.name = "recipientIds";
        input.value = user.id;
        groupHiddenInputs.append(input);
      });
      readyToCompose = groupUsers.size >= 2;
      stepNote.textContent = "Selecciona al menos 2 usuarios para habilitar el formulario de mensaje y sus plantillas.";
      submitBtn.textContent = "Revisar y enviar al grupo";
    } else {
      selectedCard.hidden = true;
      groupBox.hidden = true;
      resultsBox.hidden = true;
      readyToCompose = activeCount !== "0";
      stepNote.textContent = `No hay usuarios activos vinculados a ${systemName} para enviar.`;
      submitBtn.textContent = "Revisar y enviar a todos";
    }

    form.hidden = !readyToCompose;
    fields.disabled = !readyToCompose;
    stepNote.hidden = readyToCompose;
  }

  function renderGroupChips() {
    groupChips.replaceChildren();
    groupCount.textContent = `${groupUsers.size} ${groupUsers.size === 1 ? "seleccionado" : "seleccionados"}`;
    groupHint.textContent = groupUsers.size < 2
      ? "Selecciona al menos 2 usuarios para habilitar el envío grupal."
      : "Listo para redactar y enviar al grupo seleccionado.";

    groupUsers.forEach((user) => {
      const chip = document.createElement("span");
      chip.className = "msg-chip";
      const text = document.createElement("span");
      text.textContent = user.name ? `${user.name} (${user.email})` : user.email;
      const remove = document.createElement("button");
      remove.type = "button";
      remove.setAttribute("aria-label", `Quitar a ${user.name || user.email}`);
      remove.textContent = "×";
      remove.addEventListener("click", () => {
        groupUsers.delete(user.id);
        syncFormState();
      });
      chip.append(text, remove);
      groupChips.append(chip);
    });
  }

  function renderResults(users) {
    resultsBox.replaceChildren();
    if (!users.length) {
      resultsBox.hidden = true;
      setStatus(`No se encontraron cuentas activas de ${systemName} con ese criterio.`, false);
      return;
    }
    setStatus(`${users.length} ${users.length === 1 ? "resultado" : "resultados"} encontrados.`, false);
    users.forEach((user) => {
      const option = document.createElement("button");
      option.type = "button";
      option.className = "msg-result-item";
      option.setAttribute("role", "option");
      const alreadyAdded = mode === "GROUP" && groupUsers.has(user.id);
      option.disabled = alreadyAdded;

      const name = document.createElement("strong");
      name.textContent = user.name || user.email;
      const email = document.createElement("small");
      const roleInfo = user.roleLabel ? ` · ${user.roleLabel}` : "";
      email.textContent = alreadyAdded
        ? `${user.email}${roleInfo} · Ya agregado`
        : `${user.email}${roleInfo}`;
      option.append(name, email);

      option.addEventListener("click", () => {
        if (mode === "INDIVIDUAL") {
          selectedUser = user;
          searchInput.value = "";
        } else if (mode === "GROUP") {
          groupUsers.set(user.id, user);
          searchInput.value = "";
          resultsBox.hidden = true;
          setStatus("Escribe otro nombre o correo para agregar más usuarios.", false);
        }
        syncFormState();
      });
      resultsBox.append(option);
    });
    resultsBox.hidden = false;
  }

  async function runSearch(query) {
    const reqId = ++searchSeq;
    setStatus("Buscando usuarios…", false);
    try {
      const response = await fetch(`${searchUrl}?q=${encodeURIComponent(query)}`, {
        headers: { Accept: "application/json" },
        cache: "no-store"
      });
      if (reqId !== searchSeq) return;
      if (!response.ok) {
        resultsBox.hidden = true;
        setStatus("No se pudo consultar la lista de usuarios. Intenta de nuevo.", true);
        return;
      }
      const users = await response.json();
      if (reqId !== searchSeq) return;
      renderResults(Array.isArray(users) ? users : []);
    } catch {
      if (reqId !== searchSeq) return;
      resultsBox.hidden = true;
      setStatus("Error de conexión al buscar usuarios.", true);
    }
  }

  searchInput.addEventListener("input", () => {
    window.clearTimeout(debounceTimer);
    const query = searchInput.value.trim();
    if (query.length < 2) {
      searchSeq += 1;
      resultsBox.hidden = true;
      setStatus(`Escribe al menos dos caracteres para buscar cuentas de ${systemName}.`, false);
      return;
    }
    debounceTimer = window.setTimeout(() => runSearch(query), 240);
  });

  changeBtn.addEventListener("click", () => {
    selectedUser = null;
    resultsBox.hidden = true;
    searchInput.value = "";
    syncFormState();
    searchInput.focus();
  });

  groupClearBtn.addEventListener("click", () => {
    groupUsers.clear();
    syncFormState();
  });

  modeRadios.forEach((radio) => {
    radio.addEventListener("change", () => {
      if (!radio.checked) return;
      mode = radio.value;
      resultsBox.hidden = true;
      setStatus(`Escribe al menos dos caracteres para buscar cuentas de ${systemName}.`, false);
      syncFormState();
    });
  });

  templatePicker.addEventListener("change", () => {
    const option = templatePicker.selectedOptions[0];
    if (!option || !option.value) return;
    categorySelect.value = option.dataset.category || "GENERAL";
    subjectInput.value = option.dataset.subject || "";
    bodyInput.value = option.dataset.body || "";
    updateCharCount();
  });

  bodyInput.addEventListener("input", updateCharCount);

  form.addEventListener("submit", (event) => {
    if (confirmed) return;
    if (!form.reportValidity()) {
      event.preventDefault();
      return;
    }
    event.preventDefault();

    if (mode === "INDIVIDUAL" && selectedUser) {
      confirmAudience.textContent = `${selectedUser.name || selectedUser.email} (${selectedUser.email})`;
    } else if (mode === "GROUP") {
      confirmAudience.textContent = `Grupo de ${groupUsers.size} usuarios de ${systemName}`;
    } else {
      confirmAudience.textContent = activeCount
        ? `Todos los usuarios activos de ${systemName} (${activeCount})`
        : `Todos los usuarios activos de ${systemName}`;
    }
    confirmCategory.textContent = categoryLabels[categorySelect.value] || "General";
    confirmSubject.textContent = subjectInput.value.trim();
    confirmBody.textContent = bodyInput.value.trim();
    confirmDialog.showModal();
  });

  confirmEdit.addEventListener("click", () => confirmDialog.close());
  confirmCancelTop.addEventListener("click", () => confirmDialog.close());
  confirmSubmit.addEventListener("click", () => {
    confirmed = true;
    confirmSubmit.disabled = true;
    submitBtn.disabled = true;
    confirmDialog.close();
    form.submit();
  });

  updateCharCount();
  syncFormState();
})();
