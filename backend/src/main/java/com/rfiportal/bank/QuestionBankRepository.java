package com.rfiportal.bank;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface QuestionBankRepository extends JpaRepository<QuestionBankItem, UUID> {

    /** Empty-string parameters mean "no filter". Text search is case-insensitive and literal (no LIKE wildcards). */
    @Query(value = """
            SELECT * FROM question_bank
            WHERE active = true
              AND (:category = '' OR category = :category)
              AND (:q = '' OR position(lower(:q) in lower(coalesce(category, ''))) > 0
                           OR position(lower(:q) in lower(title)) > 0
                           OR position(lower(:q) in lower(coalesce(question_json ->> 'name', ''))) > 0)
            ORDER BY created_at DESC, id
            """, nativeQuery = true)
    List<QuestionBankItem> search(@Param("category") String category, @Param("q") String q);
}
