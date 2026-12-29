package logicfl.analyzer;

import java.util.Set;
import java.util.TreeSet;

import org.eclipse.jdt.core.dom.ASTNode;
import org.eclipse.jdt.core.dom.ASTVisitor;
import org.eclipse.jdt.core.dom.ClassInstanceCreation;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.IMethodBinding;
import org.eclipse.jdt.core.dom.ITypeBinding;
import org.eclipse.jdt.core.dom.IVariableBinding;
import org.eclipse.jdt.core.dom.MethodDeclaration;
import org.eclipse.jdt.core.dom.MethodInvocation;
import org.eclipse.jdt.core.dom.SimpleName;
import org.eclipse.jdt.core.dom.SuperMethodInvocation;

import logicfl.utils.Configuration;

/**
 * Classes declaring the methods and fields referenced in the methods of a class which appear in stack traces
 * (methods containing a trace line). Used to extend the scope of static analysis by one step,
 * so that rules can follow values returned by completed calls and objects created elsewhere.
 */
public class ReferencedClasses {

    public static Set<String> collect(CompilationUnit cu, Set<Integer> traceLines, String prefix) {
        Set<String> classes = new TreeSet<>();
        cu.accept(new ASTVisitor() {
            @Override
            public boolean visit(MethodDeclaration node) {
                int start = cu.getLineNumber(node.getStartPosition());
                int end = cu.getLineNumber(node.getStartPosition() + node.getLength() - 1);
                for(int line : traceLines) {
                    if(start <= line && line <= end) {
                        node.accept(new ReferenceVisitor(classes, prefix));
                        break;
                    }
                }
                return true;
            }
        });
        return classes;
    }

    private static class ReferenceVisitor extends ASTVisitor {
        private final Set<String> classes;
        private final String prefix;

        ReferenceVisitor(Set<String> classes, String prefix) {
            this.classes = classes;
            this.prefix = prefix;
        }

        private void add(ITypeBinding type) {
            if(type == null)
                return;
            type = type.getErasure();
            while(type.getDeclaringClass() != null)
                type = type.getDeclaringClass();
            String name = type.getQualifiedName();
            if(name != null && !name.isEmpty() && Configuration.isTarget(name, prefix))
                classes.add(name);
        }

        private void addMethod(IMethodBinding mb) {
            if(mb != null)
                add(mb.getDeclaringClass());
        }

        @Override
        public boolean visit(MethodInvocation node) {
            addMethod(node.resolveMethodBinding());
            return true;
        }

        @Override
        public boolean visit(SuperMethodInvocation node) {
            addMethod(node.resolveMethodBinding());
            return true;
        }

        @Override
        public boolean visit(ClassInstanceCreation node) {
            addMethod(node.resolveConstructorBinding());
            return true;
        }

        @Override
        public boolean visit(SimpleName node) {
            if(node.resolveBinding() instanceof IVariableBinding vb && vb.isField())
                add(vb.getDeclaringClass());
            return true;
        }

        @Override
        public void preVisit(ASTNode node) {
        }
    }
}
