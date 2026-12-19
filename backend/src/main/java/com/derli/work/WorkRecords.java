package com.derli.work;

import com.derli.collab.RecordAccess;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@RequiredArgsConstructor
class WorkRecords {
    private final TaskService tasks;
    private final ProjectService projects;

    @Bean
    RecordAccess taskRecord() {
        return new RecordAccess() {
            @Override
            public String entity() {
                return "TASK";
            }

            @Override
            public void read(Long id) {
                tasks.find(id);
            }

            @Override
            public boolean comments() {
                return true;
            }

            @Override
            public String title(Long id) {
                TaskService.Row t = tasks.find(id);
                return t.code() + " " + t.title();
            }

            @Override
            public String link(Long id) {
                return "/isler/" + id;
            }

            @Override
            public Long typeId(Long id) {
                return tasks.find(id).typeId();
            }

            @Override
            public boolean visibleTo(Long id, Long userId) {
                return projects.isMember(tasks.find(id).projectId(), userId);
            }
        };
    }

    @Bean
    RecordAccess projectRecord() {
        return new RecordAccess() {
            @Override
            public String entity() {
                return "PROJECT";
            }

            @Override
            public void read(Long id) {
                projects.find(id);
            }

            @Override
            public void write(Long id) {
                projects.requireManager();
                projects.find(id);
            }
        };
    }
}
