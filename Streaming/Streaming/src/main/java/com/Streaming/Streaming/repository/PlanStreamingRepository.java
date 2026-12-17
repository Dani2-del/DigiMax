package com.Streaming.Streaming.repository;

import java.util.List;

import org.springframework.data.mongodb.repository.MongoRepository;

import com.Streaming.Streaming.model.PlanStreaming;

public interface PlanStreamingRepository extends MongoRepository<PlanStreaming, String> {

    List<PlanStreaming> findByActivoTrue();
}
