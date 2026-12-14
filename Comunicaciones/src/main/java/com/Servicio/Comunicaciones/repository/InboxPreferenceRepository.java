package com.Servicio.Comunicaciones.repository;

import org.springframework.data.mongodb.repository.MongoRepository;

import com.Servicio.Comunicaciones.model.InboxPreference;

public interface InboxPreferenceRepository extends MongoRepository<InboxPreference, String> { }
