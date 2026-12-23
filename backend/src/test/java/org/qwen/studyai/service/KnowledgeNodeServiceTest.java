package org.qwen.studyai.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.qwen.studyai.repository.HomeworkReviewRepository;
import org.qwen.studyai.repository.KnowledgeNodeRepository;
import org.qwen.studyai.repository.KnowledgeTreeRepository;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 知识树节点增量重建：同名节点复用原 ID，删除节点同步清理批改关联，不再整树先删后插。
 */
@ExtendWith(MockitoExtension.class)
class KnowledgeNodeServiceTest {

    @Mock
    private KnowledgeNodeRepository nodeRepository;
    @Mock
    private KnowledgeTreeRepository treeRepository;
    @Mock
    private HomeworkReviewRepository reviewRepository;

    private KnowledgeNodeService service;

    @BeforeEach
    void setUp() {
        service = new KnowledgeNodeService(nodeRepository, treeRepository, reviewRepository, new ObjectMapper());
    }

    private static final String CONTENT = """
            {"chapters":[{"title":"Unit 1","summary":"s","sections":[
              {"title":"Lesson 1","points":[{"name":"新增知识点","detail":"d"}]}]}]}
            """;

    @Test
    void rebuildReusesMatchingNodeIdsAndCleansRemovedOnes() {
        List<KnowledgeNodeRepository.NodeRow> oldRows = List.of(
                new KnowledgeNodeRepository.NodeRow(1L, null, "CHAPTER", "Unit 1", 0),
                new KnowledgeNodeRepository.NodeRow(2L, 1L, "SECTION", "Lesson 1", 0),
                new KnowledgeNodeRepository.NodeRow(3L, 2L, "POINT", "被删知识点", 0));
        when(nodeRepository.listByTree(7L)).thenReturn(oldRows);
        when(nodeRepository.insert(anyLong(), anyLong(), any(), anyString(), anyString(), anyInt(), any()))
                .thenReturn(100L);

        int count = service.rebuild(7L, 9L, CONTENT);

        assertThat(count).isEqualTo(3);
        // 章/节同名：原地更新并复用原 ID，绝不触发整树删除
        verify(nodeRepository).updateNode(eq(1L), isNull(), eq("Unit 1"), eq(0), any());
        verify(nodeRepository).updateNode(eq(2L), eq(1L), eq("Lesson 1"), eq(0), any());
        verify(nodeRepository, never()).deleteByTree(anyLong());
        // 新知识点没有同名旧节点：按新插入处理，父节点仍是复用的小节 ID
        verify(nodeRepository).insert(eq(7L), eq(9L), eq(2L), eq("POINT"), eq("新增知识点"), eq(0), anyString());
        // 被删节点：先清理 review_item_node 关联再删除节点行
        verify(reviewRepository).removeNodeRefs(List.of(3L));
        verify(nodeRepository).deleteByIds(List.of(3L));
    }

    @Test
    void rebuildWithoutOldNodesOnlyInserts() {
        when(nodeRepository.listByTree(7L)).thenReturn(List.of());
        when(nodeRepository.insert(anyLong(), anyLong(), any(), anyString(), anyString(), anyInt(), any()))
                .thenReturn(11L, 12L, 13L);

        int count = service.rebuild(7L, 9L, CONTENT);

        assertThat(count).isEqualTo(3);
        verify(nodeRepository, never()).updateNode(anyLong(), any(), anyString(), anyInt(), any());
        verify(reviewRepository, never()).removeNodeRefs(any());
        verify(nodeRepository, never()).deleteByIds(any());
    }
}
