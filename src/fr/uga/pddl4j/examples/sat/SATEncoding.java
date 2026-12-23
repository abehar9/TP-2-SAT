package fr.uga.pddl4j.examples.sat;

import fr.uga.pddl4j.plan.Plan;
import fr.uga.pddl4j.plan.SequentialPlan;
import fr.uga.pddl4j.problem.Problem;
import org.sat4j.core.Vec;
import org.sat4j.core.VecInt;
import org.sat4j.specs.IVecInt;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;


import fr.uga.pddl4j.problem.State;
import fr.uga.pddl4j.problem.operator.Action;
import fr.uga.pddl4j.problem.operator.Condition;
import fr.uga.pddl4j.problem.operator.Effect;
import fr.uga.pddl4j.util.BitVector;
/**
 * Encoding of a planning problem into a SAT formula (CNF), and decoding of a
 * model of this formula into a plan.
 *
 * <p>
 * The formula for a plan of maximum size n must be satisfiable if and only if
 * there is a plan of at most n steps. Each fluent at each time step and each
 * action at each time step must be represented by a SAT variable.
 * </p>
 *
 * <p>
 * SAT4J reminders:
 * </p>
 * <ul>
 * <li>a variable is a strictly positive integer (1, 2, 3, ...): 0 is not a
 * valid variable;</li>
 * <li>a literal is a variable x (x is true) or its opposite -x (x is false);</li>
 * <li>a clause is an IVecInt: new VecInt(new int[] {x, -y, z}) means
 * (x OR NOT y OR z);</li>
 * <li>add a clause to the formula with: clauses.push(new VecInt(new int[] {...}));</li>
 * <li>a model returned by the solver is an int[] containing, for each variable
 * v, v if v is true and -v if v is false.</li>
 * </ul>
 *
 * <p>
 * See {@link Helpers} to know how to access the fluents, the actions, the
 * initial state and the goal of the problem.
 * </p>
 *
 * <p>
 * TODO (students): complete all the methods of this class.
 * </p>
 */
public class SATEncoding {

    /**
     * The problem to encode.
     */
    private final Problem problem;

    /**
     * Creates the encoding of a problem.
     *
     * @param problem the problem to encode.
     */
    public SATEncoding(Problem problem) {
        this.problem = problem;
    }

    // ==================================================================================
    // VARIABLES OF THE FORMULA
    // ==================================================================================

    /**
     * Returns the number of variables of the formula for a plan of maximum size
     * sizePlan (used to initialize the SAT solver).
     *
     * @param sizePlan the maximum size of the plan.
     * @return the number of variables.
     */
    public int getNumberOfVariables(int sizePlan) {
        int nbFluents = problem.getFluents().size();
        int nbActions = problem.getActions().size();
        return (sizePlan + 1 ) * nbFluents + sizePlan * nbActions;
    }

    // ==================================================================================
    // ENCODING
    // ==================================================================================

    /**
     * Encodes the initial state.
    *  @param sizePlan size of the plan 
     * @param clauses the formula to which the clauses are added.
     * @problem grounded model 
     */
    private void encodeInitialState(int sizePlan, Vec<IVecInt> clauses) {
        BitVector positiveInit = problem.getInitialState().getPositiveFluents();
        int nbFluents = problem.getFluents().size();
    
        for (int f = 0; f < nbFluents; f++) {
            int var = fluentVar(f, 0, sizePlan);
            if (positiveInit.get(f)) {
                clauses.push(new VecInt(new int[]{var}));
            } else {
                clauses.push(new VecInt(new int[]{-var}));
            }
        }
    }

    /**
     * Encodes the goal.
     *
     * @param sizePlan the maximum size of the plan.
     * @param clauses  the formula to which the clauses are added.
     */
    private void encodeGoal(int sizePlan, Vec<IVecInt> clauses) {
        Condition goal = problem.getGoal();
        if (goal == null) {
            return;
        }
    
        for (int f : Helpers.getFluentIndices(goal.getPositiveFluents())) {
            clauses.push(new VecInt(new int[]{fluentVar(f, sizePlan, sizePlan)}));
        }
        
        for (int f : Helpers.getFluentIndices(goal.getNegativeFluents())) {
            clauses.push(new VecInt(new int[]{-fluentVar(f, sizePlan, sizePlan)}));
        }

    }

    /**
     * Encodes the actions: their preconditions and their effects.
     *
     * @param sizePlan the maximum size of the plan.
     * @param clauses  the formula to which the clauses are added.
     */
    private void encodeActions(int sizePlan, Vec<IVecInt> clauses) {
        List<Action> actions = problem.getActions();
    
        for (int t = 0; t < sizePlan; t++) {
            for (int a = 0; a < actions.size(); a++) {
                Action action = actions.get(a);
                int actVar = actionVar(a, t, sizePlan);
    
                // Preconditions at time t: action(a, t) -> pre(f, t)  ===  (-actVar OR +f_t)
                Condition pre = action.getPrecondition();
                if (pre != null) {
                    for (int f : Helpers.getFluentIndices(pre.getPositiveFluents())) {
                        clauses.push(new VecInt(new int[]{-actVar, fluentVar(f, t, sizePlan)}));
                    }
                    for (int f : Helpers.getFluentIndices(pre.getNegativeFluents())) {
                        clauses.push(new VecInt(new int[]{-actVar, -fluentVar(f, t, sizePlan)}));
                    }
                }
    
                // Unconditional effects at time t + 1: action(a, t) -> eff(f, t+1)
                Effect eff = action.getUnconditionalEffect();
                if (eff != null) {
                    for (int f : Helpers.getFluentIndices(eff.getPositiveFluents())) {
                        clauses.push(new VecInt(new int[]{-actVar, fluentVar(f, t + 1, sizePlan)}));
                    }
                    for (int f : Helpers.getFluentIndices(eff.getNegativeFluents())) {
                        clauses.push(new VecInt(new int[]{-actVar, -fluentVar(f, t + 1, sizePlan)}));
                    }
                }
            }
        }
    }

    /** ??
     * Encodes the explanatory frame axioms: if a fluent changes its value between
     * two consecutive time steps, an action that can cause this change was
     * executed.
     *
     * @param sizePlan the maximum size of the plan.
     * @param clauses  the formula to which the clauses are added.
     */
    private void encodeFrameAxioms(int sizePlan, Vec<IVecInt> clauses) {
        int nbFluents = problem.getFluents().size();
        List<Action> actions = problem.getActions();

        List<List<Integer>> adders = new ArrayList<>(nbFluents);
        List<List<Integer>> deleters = new ArrayList<>(nbFluents);
        for (int f = 0; f < nbFluents; f++) {
            adders.add(new ArrayList<>());
            deleters.add(new ArrayList<>());
        }

        for (int a = 0; a < actions.size(); a++) {
            Effect eff = actions.get(a).getUnconditionalEffect();
            if (eff == null) {
                continue;
            }
            for (int f : Helpers.getFluentIndices(eff.getPositiveFluents())) {
                adders.get(f).add(a);
            }
            for (int f : Helpers.getFluentIndices(eff.getNegativeFluents())) {
                deleters.get(f).add(a);
            }
        }

        for (int t = 0; t < sizePlan; t++) {
            for (int f = 0; f < nbFluents; f++) {
                int fNow = fluentVar(f, t, sizePlan);
                int fNext = fluentVar(f, t + 1, sizePlan);

                // f(t) AND f(t+1) -> some action that adds f runs at t
                IVecInt addClause = new VecInt();
                addClause.push(fNow);
                addClause.push(-fNext);
                for (int a : adders.get(f)) {
                    addClause.push(actionVar(a, t, sizePlan));
                }
                clauses.push(addClause);

                // f(t) AND !f(t+1) -> some action that deletes f runs at t
                IVecInt delClause = new VecInt();
                delClause.push(-fNow);
                delClause.push(fNext);
                for (int a : deleters.get(f)) {
                    delClause.push(actionVar(a, t, sizePlan));
                }
                clauses.push(delClause);
            }
        }
    }
    

    /**
     * Encodes the mutual exclusion of the actions: at most one action is executed
     * at each time step.
     *
     * @param sizePlan the maximum size of the plan.
     * @param clauses  the formula to which the clauses are added.
     */
    private void encodeActionMutex(int sizePlan, Vec<IVecInt> clauses) {
        int nbActions = problem.getActions().size();

        for (int t = 0; t < sizePlan; t++) {
            for (int i = 0; i < nbActions; i++) {
                int actI = actionVar(i, t, sizePlan);
                for (int j = i + 1; j < nbActions; j++) {
                    int actJ = actionVar(j, t, sizePlan);
                    clauses.push(new VecInt(new int[]{-actI, -actJ}));
                }
            }
        }
    }

    /**
     * Encodes the problem into a CNF formula that is satisfiable if and only if
     * there is a plan of at most sizePlan steps.
     *
     * @param sizePlan the maximum size of the plan.
     * @return the clauses of the formula.
     */
    public Vec<IVecInt> encode(int sizePlan) {
        Vec<IVecInt> clauses = new Vec<>();
        encodeInitialState(sizePlan, clauses);
        encodeGoal(sizePlan, clauses);
        encodeActions(sizePlan, clauses);
        encodeFrameAxioms(sizePlan, clauses);
        encodeActionMutex(sizePlan, clauses);
        return clauses;
    }

    // ==================================================================================
    // DECODING
    // ==================================================================================

    /**
     * Builds the plan from a model of the formula.
      * Use plan.add(plan.size(), action) to add an action at the end of the plan
     * (the actions must be added in the order of the time steps).
     *
     * @param model    the model returned by the SAT solver.
     * @param sizePlan the maximum size of the plan.
     * @return the plan.
     */
    public Plan decode(int[] model, int sizePlan) {
        Plan plan = new SequentialPlan();
        if (model == null || sizePlan <= 0) {
            return plan;
        }

        // Store true (positive) SAT variable IDs for O(1) lookup regardless of ordering
        Set<Integer> trueVars = new HashSet<>();
        for (int lit : model) {
            if (lit > 0) {
                trueVars.add(lit);
            }
        }

        List<Action> actions = problem.getActions();
        int nbActions = actions.size();

        for (int t = 0; t < sizePlan; t++) {
            for (int a = 0; a < nbActions; a++) {
                int actVar = actionVar(a, t, sizePlan);
                if (trueVars.contains(actVar)) {
                    plan.add(plan.size(), actions.get(a));
                    break; // With action mutexes, at most one action runs at t
                }
            }
        }

       //For debugging: System.out.println("Decoded actions: " + plan.size());
        return plan;
    }   
    /**
     * Returns var of fluent at a certain time step 
      *
     * @param f  fluent
     * @param t  timestep 
     * @return var of fluent
     */
    private int fluentVar(int f, int t, int sizePlan) {
        int nbFluents = problem.getFluents().size();
        return t * nbFluents + f + 1;
    }

        /**
     * Returns var of the action at a certain time step 
      *
     * @param a  action
     * @param t  timestep 
     * @return var of action
     */
    private int actionVar(int a, int t, int sizePlan) {
        int nbFluents = problem.getFluents().size();
        int nbActions = problem.getActions().size();
        return (sizePlan + 1) * nbFluents + t * nbActions + a + 1;
    }
}
