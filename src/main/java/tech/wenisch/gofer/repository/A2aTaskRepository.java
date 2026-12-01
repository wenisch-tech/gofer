package tech.wenisch.gofer.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import tech.wenisch.gofer.entity.A2aTask;
import tech.wenisch.gofer.entity.BinaryRequest;

import java.util.List;

public interface A2aTaskRepository extends JpaRepository<A2aTask, String> {

    List<A2aTask> findAllByRequest(BinaryRequest request);
}
